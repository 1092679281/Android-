package com.mcarplay.app.airplay

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object ControllerIdentityStore {
    private const val KEY_ALIAS = "airplay-controller-identity-v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val PRIVATE_KEY_BYTES = 32
    private const val PAIRING_ID = "pairingId"
    private const val LEGACY_KEY = "privateKey"
    private const val ENCRYPTED_KEY = "encryptedPrivateKeyV1"

    @Synchronized
    fun loadOrCreate(context: Context?): ControllerIdentity {
        if (context == null) {
            val pair = AirPlayCrypto.ed25519Generate()
            return ControllerIdentity(UUID.randomUUID().toString(), pair.privateKey, pair.publicKey)
        }
        val preferences = context.getSharedPreferences("airplay_identity", Context.MODE_PRIVATE)
        val storedId = preferences.getString(PAIRING_ID, null)
        val encrypted = preferences.getString(ENCRYPTED_KEY, null)
        val pairingId = storedId ?: UUID.randomUUID().toString()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey =
            if (encrypted != null) {
                check(storedId != null) { "Missing AirPlay identity identifier" }
                val wrappingKey = checkNotNull(keyStore.getKey(KEY_ALIAS, null) as? SecretKey) { "Missing AirPlay wrapping key" }
                decrypt(wrappingKey, storedId, encrypted)
            } else {
                val legacy = preferences.getString(LEGACY_KEY, null)
                val seed =
                    if (legacy != null) {
                        check(storedId != null) { "Missing legacy AirPlay identity identifier" }
                        Base64.getDecoder().decode(legacy)
                    } else {
                        AirPlayCrypto.ed25519Generate().privateKey
                    }
                check(seed.size == PRIVATE_KEY_BYTES) { "Invalid AirPlay private key size" }
                val wrappingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: generateWrappingKey()
                val ciphertext = encrypt(wrappingKey, pairingId, seed)
                check(
                    preferences
                        .edit()
                        .putString(PAIRING_ID, pairingId)
                        .putString(ENCRYPTED_KEY, ciphertext)
                        .remove(LEGACY_KEY)
                        .commit(),
                ) { "Could not persist AirPlay identity" }
                seed
            }
        return ControllerIdentity(pairingId, privateKey, AirPlayCrypto.ed25519PublicKey(privateKey))
    }

    private fun generateWrappingKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec
                    .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }

    internal fun encrypt(
        key: SecretKey,
        pairingId: String,
        seed: ByteArray,
    ): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        check(cipher.iv.size == IV_BYTES)
        cipher.updateAAD(pairingId.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(seed))
    }

    internal fun decrypt(
        key: SecretKey,
        pairingId: String,
        ciphertext: String,
    ): ByteArray {
        val bytes = Base64.getDecoder().decode(ciphertext)
        check(bytes.size == IV_BYTES + PRIVATE_KEY_BYTES + TAG_BITS / Byte.SIZE_BITS) { "Invalid encrypted AirPlay identity size" }
        val cipher =
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            }
        cipher.updateAAD(pairingId.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }
}
