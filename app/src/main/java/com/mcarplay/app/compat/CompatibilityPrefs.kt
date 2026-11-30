package com.mcarplay.app.compat

import android.content.Context

/**
 * 兼容兜底开关（均默认关）。打开后恢复统一兼容策略之前的宽松行为，供个别车机
 * 尝试；它们没有实车证据，不是推荐设置，用户指南见 README「兼容兜底开关」。
 */
object CompatibilityPrefs {
    private const val PREFS = "settings"
    private const val KEY_PLAIN_FALLBACK = "compat_plain_fallback"
    private const val KEY_VEHICLE_PRESET = "compat_vehicle_preset"
    private const val KEY_AUDIO_BASELINE = "compat_audio_baseline"
    private const val KEY_E2LB_DUAL_GROUP = "e2lb_dual_group_4300_experiment"
    private const val KEY_E2LB_DUAL_GROUP_FALLBACK_PREFIX = "e2lb_dual_group_4300_fallback_"

    private const val KEY_PASSAT_RETURN = "compat_passat_return_strategy"

    const val PLAIN_FALLBACK_DEFAULT = false
    const val AUDIO_BASELINE_DEFAULT = false

    /** 配对失败（非 403）但 RTSP 连上过时，再试一次 et=NONE 明文会话。 */
    fun plainFallback(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PLAIN_FALLBACK, PLAIN_FALLBACK_DEFAULT)

    fun setPlainFallback(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAIN_FALLBACK, enabled)
            .apply()
    }

    /** 主页手动选择的车型适配；默认 [VehiclePreset.AUTO]。 */
    fun vehiclePreset(context: Context): VehiclePreset =
        VehiclePreset.parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_VEHICLE_PRESET, null))

    fun setVehiclePreset(
        context: Context,
        preset: VehiclePreset,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VEHICLE_PRESET, preset.name)
            .apply()
    }

    /** 接收端没有可用的媒体音频声明时，仍按协议基线（PCM 48k）尝试出声。 */
    fun audioBaseline(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUDIO_BASELINE, AUDIO_BASELINE_DEFAULT)

    fun setAudioBaseline(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUDIO_BASELINE, enabled)
            .apply()
    }

    /** E2LB-specific 0x4300 dual-group A/B experiment. OFF unless explicitly selected. */
    fun e2lbDualGroup(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_E2LB_DUAL_GROUP, false)

    fun setE2lbDualGroup(
        context: Context,
        enabled: Boolean,
    ) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putBoolean(KEY_E2LB_DUAL_GROUP, enabled)
        // A deliberate user change starts a fresh A/B experiment for every remembered receiver.
        prefs.all.keys
            .filter { it.startsWith(KEY_E2LB_DUAL_GROUP_FALLBACK_PREFIX) }
            .forEach(editor::remove)
        editor.apply()
    }

    /** True when this receiver previously restarted iAP2 after a written DUAL_GROUP request. */
    fun e2lbSingleGroupFallbackFor(
        context: Context,
        receiverFingerprint: String?,
    ): Boolean {
        if (!ReceiverFingerprint.isE2lbAvailabilityFingerprint(receiverFingerprint)) return false
        return context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_E2LB_DUAL_GROUP_FALLBACK_PREFIX + receiverFingerprint, false)
    }

    /** Persist only a stable one-way receiver fingerprint, never the raw Bluetooth address or name. */
    fun rememberE2lbSingleGroupFallback(
        context: Context,
        receiverFingerprint: String,
    ): Boolean {
        if (!ReceiverFingerprint.isE2lbAvailabilityFingerprint(receiverFingerprint)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_E2LB_DUAL_GROUP, false)) return false
        prefs.edit().putBoolean(KEY_E2LB_DUAL_GROUP_FALLBACK_PREFIX + receiverFingerprint, true).apply()
        return true
    }

    /** 帕萨特「回主界面再进」实验策略；默认关，仅用户手动选择时生效。 */
    fun passatReturnStrategy(context: Context): PassatReturnStrategy =
        PassatReturnStrategy.fromKey(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PASSAT_RETURN, null))

    fun setPassatReturnStrategy(
        context: Context,
        strategy: PassatReturnStrategy,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PASSAT_RETURN, strategy.key)
            .apply()
    }
}
