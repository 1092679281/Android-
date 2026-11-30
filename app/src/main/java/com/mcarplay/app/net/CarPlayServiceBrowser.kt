package com.mcarplay.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper

/**
 * mDNS 服务发现：找到接收端（车机/xcertplay）广播的 _airplay._tcp，
 * 解析出 AirPlay 端点与 TXT 记录（deviceid/features/pi/pk/model…）。
 *
 * 真实时序中这一步发生在加入车机热点之后、发起 AirPlay 主会话之前。
 */
class CarPlayServiceBrowser(
    context: Context,
    private val log: (String) -> Unit,
    /** 结果验收：只缓存/上报真正的车机端点（手机双归属时 mDNS 会混入其它 AirPlay 设备）。 */
    private val accept: (NsdServiceInfo) -> Boolean = { true },
    private val onEndpoint: (NsdServiceInfo) -> Unit = {},
) {
    companion object {
        const val AIRPLAY_TYPE = "_airplay._tcp"
        const val CARPLAY_CTRL_TYPE = "_carplay-ctrl._tcp"
        private const val TAG = "NSD"
    }

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val callbackExecutor = context.mainExecutor
    private val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
    private val callbacks = Handler(Looper.getMainLooper())
    private var multicastLock: WifiManager.MulticastLock? = null

    /**
     * 已解析到的 `_airplay._tcp`（本网段）。在加入车机热点的瞬间就开始后台发现，
     * 到真正需要端点地址时通常已命中——对照 catplay：它用常驻 Bonjour cache +
     * `watch`，收到 ctrl 邀请时地址现成；我们此前才在配对前现查，白等好几秒。
     */
    @Volatile
    private var resolved: NsdServiceInfo? = null

    /** 每次清缓存/换网递增；旧网段的异步 resolve 回调不能把结果写回新代次。 */
    @Volatile
    private var cacheGeneration = 0
    private val serviceTokens = mutableMapOf<Pair<String, String>, Any>()

    private fun serviceKey(info: NsdServiceInfo) = info.serviceName to info.serviceType

    /** 新会话开始时清掉上一轮缓存（车机可能换了地址/端口）。 */
    private fun resetCache() {
        cacheGeneration++
        serviceTokens.clear()
        resolved = null
    }

    /**
     * 等已解析结果（轮询缓存）。返回 null = 超时仍未发现。
     * 调用方通常在等待期间继续做别的事（绑定网络、握手），不是纯粹的阻塞 sleep。
     */
    fun awaitEndpoint(timeoutMillis: Long): NsdServiceInfo? {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMillis
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            resolved?.let { return it }
            try {
                Thread.sleep(100)
            } catch (_: InterruptedException) {
                return resolved
            }
        }
        return resolved
    }

    @Synchronized
    fun start(
        serviceType: String = AIRPLAY_TYPE,
        network: android.net.Network? = null,
    ) {
        if (discoveryListener != null) return
        val listener = newDiscoveryListener()
        discoveryListener = listener
        multicastLock =
            runCatching {
                wifiManager?.createMulticastLock("mcarplay:AirPlayDiscovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.onFailure { log("$TAG: 多播锁获取失败（${it.javaClass.simpleName}）") }.getOrNull()
        try {
            if (network != null && android.os.Build.VERSION.SDK_INT >= 33) {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, network, callbackExecutor, listener)
                log("$TAG: 发现范围限定为已核对的车机 Network")
            } else {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                log("$TAG: 发现范围未限定 Network（等待后续车机网络绑定）")
            }
        } catch (error: RuntimeException) {
            stop()
            log("$TAG: 发现启动异常（${error.javaClass.simpleName}）")
        }
    }

    /** 新网络需要重新订阅，清缓存本身不能让 NSD 重报已经发现的服务。 */
    @Synchronized
    fun restart(
        serviceType: String = AIRPLAY_TYPE,
        network: android.net.Network? = null,
    ) {
        stop()
        start(serviceType, network)
    }

    @Synchronized
    fun stop() {
        val listener = discoveryListener
        discoveryListener = null
        resetCache()
        callbacks.removeCallbacksAndMessages(null)
        if (listener != null) {
            runCatching { nsdManager.stopServiceDiscovery(listener) }
            log("$TAG: 停止发现")
        }
        releaseMulticastLock()
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock
        multicastLock = null
        runCatching { lock?.release() }
    }

    // 每轮发现一个新监听器：stopServiceDiscovery 是异步的，旧监听器未注销前复用会抛「listener already in use」
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private fun newDiscoveryListener(): NsdManager.DiscoveryListener {
        // 监听器建立时捕获代次；旧监听器排队到 reset/restart 之后的回调不能借用新代次。
        val generation = cacheGeneration
        return object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) {
                synchronized(this@CarPlayServiceBrowser) {
                    if (discoveryListener === this) {
                        discoveryListener = null
                        resetCache()
                        callbacks.removeCallbacksAndMessages(null)
                        releaseMulticastLock()
                    }
                }
                log("$TAG: 发现启动失败 code=$errorCode")
            }

            override fun onStopDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) {
                log("$TAG: 停止失败 code=$errorCode")
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                log("$TAG: 发现服务 ${serviceInfo.serviceName} (${serviceInfo.serviceType})，解析中…")
                val token =
                    synchronized(this@CarPlayServiceBrowser) {
                        if (generation != cacheGeneration || discoveryListener !== this) return
                        Any().also { serviceTokens[serviceKey(serviceInfo)] = it }
                    }
                resolveWithRetry(serviceInfo, attempts = 3, generation = generation, token = token)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(this@CarPlayServiceBrowser) {
                    if (generation != cacheGeneration || discoveryListener !== this) return
                    serviceTokens.remove(serviceKey(serviceInfo))
                    if (resolved?.let(::serviceKey) == serviceKey(serviceInfo)) resolved = null
                }
                log("$TAG: 服务消失 ${serviceInfo.serviceName}")
            }
        }
    }

    private fun resolveWithRetry(
        serviceInfo: NsdServiceInfo,
        attempts: Int,
        generation: Int,
        token: Any,
    ) {
        val key = serviceKey(serviceInfo)
        val listener =
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(
                    info: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && attempts > 1) {
                        synchronized(this@CarPlayServiceBrowser) {
                            if (generation != cacheGeneration || serviceTokens[key] !== token) return
                            callbacks.postDelayed({ resolveWithRetry(serviceInfo, attempts - 1, generation, token) }, 200)
                        }
                    } else {
                        log("$TAG: 解析失败 ${info.serviceName} code=$errorCode")
                    }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress ?: "no-host"
                    val txt =
                        info.attributes.entries.joinToString(", ") { (key, value) ->
                            val text =
                                if (key.lowercase() in setOf("features", "srcvers", "model")) {
                                    value
                                        ?.toString(Charsets.UTF_8)
                                        ?.trimEnd { it.code == 0 }
                                        ?.take(64)
                                        .orEmpty()
                                } else {
                                    "(value omitted)"
                                }
                            "$key=$text"
                        }
                    // 验收放在缓存之前：非车机端点（如同一 WiFi 上的 Mac）不得污染 awaitEndpoint
                    val accepted = accept(info)
                    log("$TAG: OK ${info.serviceName} -> $host:${info.port}${if (accepted) "" else "（非车机，忽略）"}")
                    if (txt.isNotEmpty()) log("$TAG: TXT $txt")
                    // resetCache 与最终写入/上报必须是同一个临界区：否则旧网段的
                    // resolve 可能在清缓存后重新写回，并把旧地址带给下一轮连接。
                    synchronized(this@CarPlayServiceBrowser) {
                        if (accepted && generation == cacheGeneration && serviceTokens[key] === token) {
                            resolved = info
                            releaseMulticastLock()
                            onEndpoint(info)
                        }
                    }
                }
            }
        synchronized(this) {
            if (generation != cacheGeneration || serviceTokens[key] !== token) return
            runCatching { nsdManager.resolveService(serviceInfo, listener) }
                .onFailure { log("$TAG: 解析启动异常（${it.javaClass.simpleName}）") }
        }
    }
}
