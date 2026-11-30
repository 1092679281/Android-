package com.mcarplay.app.airplay

import java.io.IOException

internal class PairingRejectedException(
    val path: String,
    val state: Int,
    val errorCode: Int,
) : IOException("$path state=$state TLV error=$errorCode(${PairingErrorCode.of(errorCode).label})")

internal fun decodePairingResponse(
    path: String,
    expectedState: Int,
    body: ByteArray,
): Map<Int, ByteArray> {
    val response = Tlv8.decode(body)
    val state = response[Tlv8.TYPE_STATE]?.firstOrNull()?.toInt()?.and(0xFF) ?: 0
    val error = response[Tlv8.TYPE_ERROR]?.firstOrNull()?.toInt()?.and(0xFF)
    if (error != null) throw PairingRejectedException(path, state, error)
    if (state != expectedState) throw IOException("$path state=$state expected=$expectedState")
    return response
}

internal class PairingHandshake(
    private val identity: ControllerIdentity,
    private val transport: () -> TlvTransport,
    private val reconnect: () -> Unit,
    private val log: (String) -> Unit,
    private val onSetupForbidden: () -> Unit = {},
    private val onTrustInvalidated: () -> Unit = {},
    /** pair-setup M6 的接收端身份信封及签名均验证成功后调用；失败时不调用。 */
    private val onSetupComplete: () -> Unit = {},
    /** M6 身份验证后、pair-verify 前调用；确保 verify 暂时失败时本地仍保存已验证信任。 */
    private val onSetupIdentity: (PairSetupClient.ReceiverIdentity) -> Unit = {},
) {
    data class Result(
        val keys: PairVerifyClient.ControlKeys,
        val receiver: PairSetupClient.ReceiverIdentity,
    )

    fun run(
        remembered: PairSetupClient.ReceiverIdentity?,
        advertisedKey: ByteArray?,
    ): Result {
        if (remembered != null) {
            log("PAIRING: stage=VERIFY reuse=true")
            try {
                return Result(verify(remembered.publicKey, remembered.pairingId), remembered)
            } catch (error: PairingRejectedException) {
                if (error.errorCode != 2) throw error
                onTrustInvalidated()
                log("PAIRING: 已保存的信任被明确拒绝——换新连接重新注册一次")
                reconnect()
            }
        }
        log("PAIRING: stage=SETUP reuse=false")
        val receiver =
            try {
                PairSetupClient(identity, transport(), log).run()
            } catch (error: IOException) {
                if (!error.message.orEmpty().contains("403")) throw error
                onSetupForbidden()
                // pair-setup 403 只说明接收端拒绝注册；本地没有已保存的静态身份时，
                // mDNS/0x4301 的广播公钥不是信任锚，不能拿它直接完成 pair-verify。
                log("PAIRING: pair-setup 被 403 拒绝且本地无已保存接收端身份——拒绝使用未固定广播公钥降级验证")
                throw UntrustedReceiverIdentityException("pair-setup 403：缺少已保存的接收端信任身份，拒绝未验证 pair-verify")
            }
        onSetupIdentity(receiver)
        onSetupComplete()
        if (advertisedKey != null && advertisedKey.size == 32 && !advertisedKey.contentEquals(receiver.publicKey)) {
            log("PAIRING: 广播公钥与 pair-setup M6 已验证公钥不一致——忽略广播公钥，以 M6 身份为准")
        }
        log("PAIRING: stage=VERIFY reuse=false")
        return Result(verify(receiver.publicKey, receiver.pairingId), receiver)
    }

    private fun verify(
        publicKey: ByteArray,
        receiverId: String?,
    ): PairVerifyClient.ControlKeys = PairVerifyClient(identity, transport(), log).run(publicKey, receiverId)
}
