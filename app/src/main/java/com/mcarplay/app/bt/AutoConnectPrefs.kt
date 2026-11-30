package com.mcarplay.app.bt

import android.content.Context

/**
 * 「上车自动连接」开关（默认开）：车机蓝牙 ACL 连上时是否自动拉起会话。
 *
 * 与 `DisplayPrefs.screenOffOnConnect` 一起显示在「设置 → 显示」面板；
 * 由 [CarBluetoothReceiver] 在每次 ACL 广播时读取（进程可能刚被冷启动，没有缓存）。
 */
object AutoConnectPrefs {
    private const val PREFS = "settings"
    private const val KEY = "auto_connect_on_bt"
    private const val KEY_KEEP_NETWORK = "keep_projection_on_bluetooth_loss"
    private const val KEY_CARWITH = "auto_connect_on_carwith"
    private const val STOP_ADDRESS = "auto_connect_stop_address"
    private const val STOP_TIME = "auto_connect_stop_time"
    private const val MFI_BLOCKED_ADDRESSES = "auto_connect_mfi_blocked_addresses"
    private const val MFI_BLOCK_POLICY_VERSION = "auto_connect_mfi_block_policy_version"
    private const val CURRENT_MFI_BLOCK_POLICY_VERSION = 2

    private fun migrateMfiBlockPolicyIfNeeded(preferences: android.content.SharedPreferences) {
        if (preferences.getInt(MFI_BLOCK_POLICY_VERSION, 1) >= CURRENT_MFI_BLOCK_POLICY_VERSION) return
        preferences
            .edit()
            .remove(MFI_BLOCKED_ADDRESSES)
            .putInt(MFI_BLOCK_POLICY_VERSION, CURRENT_MFI_BLOCK_POLICY_VERSION)
            .apply()
    }

    /** 默认开：这是「拉开车门就自动连」的开关，用户主动关掉才停用。 */
    const val DEFAULT = true

    fun enabled(context: Context): Boolean =
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY, DEFAULT)

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, enabled)
            .apply()
    }

    fun keepProjectionOnBluetoothLoss(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_NETWORK, false)

    fun setKeepProjectionOnBluetoothLoss(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_KEEP_NETWORK, enabled)
            .apply()
    }

    fun carWithEnabled(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CARWITH, false)

    fun setCarWithEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CARWITH, enabled)
            .apply()
    }

    fun recordManualStop(context: Context) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(STOP_ADDRESS, TargetDevicePrefs.get(context)?.address)
            .putLong(STOP_TIME, System.currentTimeMillis())
            .apply()
    }

    fun clearManualStop(context: Context) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(STOP_ADDRESS)
            .remove(STOP_TIME)
            .apply()
    }

    /**
     * Stop ACL-triggered automatic reconnect for a receiver after terminal MFi failure.
     * Manual connection remains available; a later authenticated endpoint clears this peer only.
     */
    @Synchronized
    fun blockMfiAutoConnect(
        context: Context,
        address: String?,
    ): Boolean {
        if (MfiAutoReconnectBlockPolicy.normalize(address) == null) return false
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        migrateMfiBlockPolicyIfNeeded(preferences)
        val current = preferences.getStringSet(MFI_BLOCKED_ADDRESSES, emptySet()).orEmpty().toSet()
        val next = MfiAutoReconnectBlockPolicy.block(current, address)
        if (next == current) return false
        preferences.edit().putStringSet(MFI_BLOCKED_ADDRESSES, HashSet(next)).apply()
        return true
    }

    @Synchronized
    fun isMfiAutoConnectBlocked(
        context: Context,
        address: String?,
    ): Boolean {
        if (MfiAutoReconnectBlockPolicy.normalize(address) == null) return false
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        migrateMfiBlockPolicyIfNeeded(preferences)
        val blocked =
            preferences
                .getStringSet(MFI_BLOCKED_ADDRESSES, emptySet())
                .orEmpty()
                .toSet()
        return MfiAutoReconnectBlockPolicy.isBlocked(blocked, address)
    }

    /** Called only after a later authenticated iAP2 endpoint has been delivered. */
    @Synchronized
    fun clearMfiAutoConnectBlock(
        context: Context,
        address: String?,
    ): Boolean {
        if (MfiAutoReconnectBlockPolicy.normalize(address) == null) return false
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        migrateMfiBlockPolicyIfNeeded(preferences)
        val current = preferences.getStringSet(MFI_BLOCKED_ADDRESSES, emptySet()).orEmpty().toSet()
        val next = MfiAutoReconnectBlockPolicy.clear(current, address)
        if (next == current) return false
        if (next.isEmpty()) {
            preferences.edit().remove(MFI_BLOCKED_ADDRESSES).apply()
        } else {
            preferences.edit().putStringSet(MFI_BLOCKED_ADDRESSES, HashSet(next)).apply()
        }
        return true
    }

    fun isManualStopCoolingDown(
        context: Context,
        address: String? = TargetDevicePrefs.get(context)?.address,
    ): Boolean {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!preferences.contains(STOP_TIME)) return false
        return ManualDisconnectCooldown(preferences.getString(STOP_ADDRESS, null), preferences.getLong(STOP_TIME, 0L))
            .blocks(address, System.currentTimeMillis())
    }
}
