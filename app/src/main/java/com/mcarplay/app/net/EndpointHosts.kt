package com.mcarplay.app.net

/**
 * 接收端地址候选的排序与判定（纯函数，单测覆盖）。
 *
 * 背景：安卓端很容易把「有地址」误判成「有 IPv4 地址」——奥迪 MIB3 的
 * `_airplay._tcp` 只发布链路本地 IPv6（`fe80::…%wlan0`）时，旧代码会把它整条
 * 丢掉，然后退到 `网关:7000` 兜底；而 4xxx 固件车机的网关/端口未必是
 * `10.174.189.1:7000`，于是永远连不上（2026-10-19 用户反馈的 4851 即此类）。
 *
 * 排序策略（真 iPhone / catplay 也是直接使用 Bonjour 给的地址）：
 *  1. IPv4 —— 安卓上最稳；
 *  2. 全局 IPv6；
 *  3. 链路本地 IPv6（必须带 scope 才能用，保留原样由调用方补 `%iface`）。
 * 同一个地址的带/不带 scope 形式视为重复，只保留先出现的。
 */
object EndpointHosts {
    /** Strict dotted-decimal IPv4 literal check. Never treats a DNS name as an IP address. */
    fun isIpv4(host: String): Boolean {
        if (host.isEmpty() || '%' in host || ':' in host) return false
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() &&
                part.length <= 3 &&
                part.all { it in '0'..'9' } &&
                // Reject ambiguous octal-looking forms; endpoint addresses are canonical decimal.
                (part.length == 1 || part[0] != '0') &&
                (part.toIntOrNull() ?: 256) in 0..255
        }
    }

    /** Strict IPv6 literal check, including an optional validated interface scope. */
    fun isIpv6(host: String): Boolean = parseIpv6Groups(host) != null

    fun isLinkLocalIpv6(host: String): Boolean {
        val groups = parseIpv6Groups(host) ?: return false
        val first = groups.first().toInt(16)
        return first and 0xffc0 == 0xfe80
    }

    /** 去掉 `%wlan0` / `%3` 这类 scope 后缀。 */
    fun stripScope(host: String): String = host.substringBefore('%')

    /**
     * 接收端是否给出了可尝试的地址（IPv4 或 IPv6 都算）。
     * 供「端点是否自足」「是否需要 mDNS 补全」判断，勿再写 `contains('.')`。
     */
    fun hasUsable(addresses: List<String>): Boolean = candidates(addresses).isNotEmpty()

    /** 排序 + 去重。空串/纯 scope 一律剔除。 */
    fun candidates(addresses: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>(addresses.size)

        fun add(host: String) {
            val trimmed = host.trim()
            if (trimmed.isEmpty()) return
            if (!isIpv4(trimmed) && !isIpv6(trimmed)) return
            val base = stripScope(trimmed)
            val key = base.lowercase()
            if (seen.add(key)) out += trimmed
        }
        val normalized = addresses.map(String::trim)
        normalized.filter(::isIpv4).forEach(::add)
        normalized.filter { isIpv6(it) && !isLinkLocalIpv6(it) }.forEach(::add)
        normalized.filter(::isLinkLocalIpv6).forEach(::add)
        return out
    }

    /**
     * 默认路由网关的兜底候选（mDNS 失败时用网关当车机地址）：剔除未指定地址
     * （`0.0.0.0` / `::`，即无网关的直连默认路由）后按 [candidates] 排序。
     *
     * 只取第一条默认路由会被路由顺序左右：CarPToCarL 1.2.20 在奥迪 4910 上看到排第一的是
     * IPv6 链路本地网关，8 次重连都打在这个从没通过的地址上，而同一会话 mDNS 给过可用的
     * IPv4（`docs/RELATED-PROJECTS-2026-11-05.md` 第 2 项）。
     */
    fun gatewayCandidates(defaultRouteGateways: List<String>): List<String> = candidates(defaultRouteGateways.filterNot(::isUnspecified))

    /** `0.0.0.0` 或 `::`（任意写法、可带 scope）。 */
    fun isUnspecified(host: String): Boolean {
        val trimmed = host.trim()
        if (isIpv4(trimmed)) return trimmed.split('.').all { it.toIntOrNull() == 0 }
        return parseIpv6Groups(trimmed)?.all { it == "0000" } == true
    }

    /**
     * 地址是否属于「本机所在的车机网段」。
     *
     * - IPv4：与本地 IPv4 的 /24 前缀一致（沿用旧过滤，防误连同一 WiFi 上的 Mac）；
     * - IPv6 链路本地：天然只在本链路，直接接受；
     * - IPv6 全局：与本地某个 IPv6 地址的前 64 位一致才接受（拿不到本地 IPv6 时拒绝，
     *   宁可退回网关兜底，也不把公网/家庭网络的 AirPlay 设备当车机）。
     */
    fun isSameNetwork(
        host: String,
        localIpv4: String?,
        localIpv6: List<String> = emptyList(),
    ): Boolean {
        if (isIpv4(host)) {
            val prefix = localIpv4?.substringBeforeLast('.')?.plus(".")
            return prefix == null || host.startsWith(prefix)
        }
        if (!isIpv6(host)) return false
        if (isLinkLocalIpv6(host)) return true
        val candidate = ipv6Prefix64(host) ?: return false
        return localIpv6.any { ipv6Prefix64(it) == candidate }
    }

    /** IPv6 的前 64 位（前 4 组 hextet，展开后比较；解析失败返回 null）。 */
    fun ipv6Prefix64(host: String): String? {
        val groups = parseIpv6Groups(host) ?: return null
        return groups.take(4).joinToString(":")
    }

    /**
     * Parse an IPv6 literal into eight canonical hextets without DNS resolution.
     * Supports one optional scope suffix and an IPv4-embedded tail.
     */
    private fun parseIpv6Groups(host: String): List<String>? {
        if (host.isEmpty()) return null
        val percent = host.indexOf('%')
        val address: String
        if (percent >= 0) {
            if (percent == 0 || percent != host.lastIndexOf('%')) return null
            val scope = host.substring(percent + 1)
            val validScope =
                scope.isNotEmpty() &&
                    scope.all {
                        it in 'a'..'z' ||
                            it in 'A'..'Z' ||
                            it in '0'..'9' ||
                            it == '_' ||
                            it == '-' ||
                            it == '.'
                    }
            if (!validScope) return null
            address = host.substring(0, percent)
        } else {
            address = host
        }
        if (':' !in address) return null
        if (
            address.any {
                !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.')
            }
        ) {
            return null
        }
        if (address.contains(":::")) return null

        val compressedAt = address.indexOf("::")
        if (compressedAt >= 0 && compressedAt != address.lastIndexOf("::")) return null
        val hasIpv4Tail = '.' in address
        if (hasIpv4Tail) {
            val tail = address.substringAfterLast(':', missingDelimiterValue = address)
            // IPv4-embedded IPv6 must place a valid dotted quad after the final colon.
            if (!isIpv4(tail)) return null
        }

        fun parseSide(side: String): List<String>? {
            if (side.isEmpty()) return emptyList()
            val tokens = side.split(':')
            if (tokens.any { it.isEmpty() }) return null
            val out = ArrayList<String>(tokens.size + 1)
            tokens.forEachIndexed { index, token ->
                if ('.' in token) {
                    if (index != tokens.lastIndex || !isIpv4(token)) return null
                    val octets = token.split('.').map { it.toInt() }
                    out += ((octets[0] shl 8) or octets[1]).toString(16).padStart(4, '0')
                    out += ((octets[2] shl 8) or octets[3]).toString(16).padStart(4, '0')
                } else {
                    if (token.length !in 1..4 || token.any { it.digitToIntOrNull(16) == null }) return null
                    out += token.lowercase().padStart(4, '0')
                }
            }
            return out
        }

        if (compressedAt >= 0) {
            val left = parseSide(address.substring(0, compressedAt)) ?: return null
            val right = parseSide(address.substring(compressedAt + 2)) ?: return null
            val missing = 8 - left.size - right.size
            if (missing < 1) return null
            return left + List(missing) { "0000" } + right
        }

        val groups = parseSide(address) ?: return null
        return groups.takeIf { it.size == 8 }
    }
}
