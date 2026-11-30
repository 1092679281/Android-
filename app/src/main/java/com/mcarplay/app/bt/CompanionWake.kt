package com.mcarplay.app.bt

import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/** Authorizes Android background service starts for a user-selected, associated car. */
internal class CompanionWake(
    private val context: Context,
) {
    private val manager get() = context.getSystemService(CompanionDeviceManager::class.java)

    val supported: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    @Suppress("DEPRECATION")
    fun authorized(address: String): Boolean =
        runCatching {
            val deviceManager = manager ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                deviceManager.myAssociations.any { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
            } else {
                deviceManager.associations.any { it.equals(address, ignoreCase = true) }
            }
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun authorize(
        address: String,
        onConfirmation: (IntentSender) -> Unit,
        onChanged: () -> Unit,
        onFailure: () -> Unit,
    ) {
        val deviceManager = manager
        if (!supported || deviceManager == null) {
            onFailure()
            return
        }
        val callback =
            object : CompanionDeviceManager.Callback() {
                @Deprecated("Used by Android 12")
                override fun onDeviceFound(chooserLauncher: IntentSender) = onConfirmation(chooserLauncher)

                override fun onAssociationCreated(associationInfo: android.companion.AssociationInfo) = onChanged()

                override fun onFailure(error: CharSequence?) = onFailure()
            }

        runCatching {
            val filter = BluetoothDeviceFilter.Builder().setAddress(address).build()
            val request =
                AssociationRequest
                    .Builder()
                    .setSingleDevice(true)
                    .addDeviceFilter(filter)
                    .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                deviceManager.associate(request, context.mainExecutor, callback)
            } else {
                deviceManager.associate(request, callback, Handler(Looper.getMainLooper()))
            }
        }.onFailure { onFailure() }
    }

    @Suppress("DEPRECATION")
    fun revoke(address: String): Boolean =
        runCatching {
            val deviceManager = manager ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                deviceManager.myAssociations
                    .filter { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
                    .forEach { deviceManager.disassociate(it.id) }
            } else {
                deviceManager.associations.filter { it.equals(address, ignoreCase = true) }.forEach { deviceManager.disassociate(it) }
            }
        }.isSuccess
}
