package com.mcarplay.app.airplay

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/** 身份信任链不完整或验证失败：不能通过重试/明文降级绕过。 */
internal class UntrustedReceiverIdentityException(
    message: String,
) : IOException(message)

/** pair-verify 必须持有已配对或经 pair-setup M6 验证的接收端静态 Ed25519 公钥。 */
internal fun requireTrustedReceiverStaticPublicKey(key: ByteArray?): ByteArray {
    if (key == null) {
        throw UntrustedReceiverIdentityException("pair-verify: 缺少可信接收端静态公钥；拒绝跳过身份签名验证")
    }
    if (key.size != 32) {
        throw UntrustedReceiverIdentityException("pair-verify: 接收端静态 Ed25519 公钥长度无效")
    }
    return key.copyOf()
}

/** Decode an AirPlay receiver identifier without replacement characters or log-control bytes. */
internal fun decodeReceiverIdentifier(
    bytes: ByteArray?,
    stage: String,
): String {
    if (bytes == null || bytes.isEmpty() || bytes.size > MAX_RECEIVER_IDENTIFIER_BYTES) {
        throw UntrustedReceiverIdentityException("$stage: 接收端 identifier 缺失或长度无效")
    }
    val decoded =
        try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            throw UntrustedReceiverIdentityException("$stage: 接收端 identifier 不是合法 UTF-8")
        }
    if (decoded.isBlank() || decoded.any { Character.isISOControl(it) }) {
        throw UntrustedReceiverIdentityException("$stage: 接收端 identifier 为空或包含控制字符")
    }
    return decoded
}

/** Stable, non-reversible diagnostic label; never write the raw receiver identifier to logs. */
internal fun receiverIdentifierFingerprint(bytes: ByteArray): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(bytes)
        .take(6)
        .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

private const val MAX_RECEIVER_IDENTIFIER_BYTES = 255
