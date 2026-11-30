package com.mcarplay.app.net

import com.mcarplay.app.compat.ReceiverObservation
import com.mcarplay.app.iap2.Iap2SenderSession
import com.mcarplay.app.iap2.ReceiverProfile
import com.mcarplay.app.iap2.WifiCredentialSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointResolverTest {
    @Test
    fun mDnsAddsIpv4WithoutOverwritingAuthoritativeEndpointFields() {
        val originalSignals = ReceiverProfile.Signals(model = "Car", manufacturer = "Maker")
        val original =
            endpoint(
                airPlayPort = 7000,
                ipAddresses = listOf("fe80::1%wlan0"),
                publicKey = "authoritative-key",
                receiverSignals = originalSignals,
                wifiCredentialSource = WifiCredentialSource.ACCESSORY,
            )
        val info =
            browserInfo(
                host = "10.174.189.1",
                port = 7100,
                "pk" to "mdns-key",
                "deviceid" to "AA:BB:CC:DD:EE:FF",
                "srcvers" to "280.1",
                "features" to "0x80,0x1",
            )
        val merged = resolver(endpointInfo = info).mergeBrowserEndpoint(original, info, "test", needPort = false)

        assertEquals(listOf("10.174.189.1", "fe80::1%wlan0"), merged.ipAddresses)
        assertEquals(7000, merged.airPlayPort)
        assertEquals("authoritative-key", merged.publicKey)
        assertEquals("AA:BB:CC:DD:EE:FF", merged.deviceIdentifier)
        assertEquals("280.1", merged.sourceVersion)
        assertEquals((1L shl 32) or 0x80L, merged.advertisedFeatures)
        assertEquals(originalSignals, merged.receiverSignals)
        assertEquals(WifiCredentialSource.ACCESSORY, merged.wifiCredentialSource)
    }

    @Test
    fun mDnsSuppliesMissingPortAndKeepsIpv6OnlyEndpointsUsable() {
        val original = endpoint(airPlayPort = 0, ipAddresses = listOf("fe80::1%wlan0"))
        val info = browserInfo("2001:db8::5", 7100)
        val merged = resolver(endpointInfo = info).mergeBrowserEndpoint(original, info, "test", needPort = true)

        assertEquals(listOf("2001:db8::5", "fe80::1%wlan0"), merged.ipAddresses)
        assertEquals(7100, merged.airPlayPort)
        assertFalse(merged.portIsFallback)
        assertTrue(EndpointHosts.hasUsable(merged.ipAddresses))
    }

    @Test
    fun pairingRefreshReturnsNullWhenTheBrowserAddsNoNewInformation() {
        val info = browserInfo("fe80::1", 7000)
        val original = endpoint(airPlayPort = 7000, ipAddresses = listOf("fe80::1%wlan0"))
        assertNull(resolver(endpointInfo = info).enrichEndpointFromBrowser(original, "test"))
    }

    @Test
    fun pairingRefreshReplacesFallbackPortAndAddsNewAddress() {
        val info = browserInfo("10.0.0.2", 7100, "srcvers" to "280.1")
        val original =
            endpoint(
                airPlayPort = 7000,
                ipAddresses = listOf("fe80::1%wlan0"),
                portIsFallback = true,
            )
        val refreshed = resolver(endpointInfo = info).enrichEndpointFromBrowser(original, "test")

        val result = requireNotNull(refreshed)
        assertEquals(listOf("10.0.0.2", "fe80::1%wlan0"), result.ipAddresses)
        assertEquals(7100, result.airPlayPort)
        assertFalse(result.portIsFallback)
        assertEquals("280.1", result.sourceVersion)
    }

    @Test
    fun lateEndpointKeepsStrongerWifiCredentialsAndUnionsAddresses() {
        val fallback =
            endpoint(
                ssid = "trusted-hotspot",
                passphrase = "trusted-password",
                channel = 11,
                securityType = 3,
                airPlayPort = 7000,
                ipAddresses = listOf("10.0.0.1"),
                publicKey = "fallback-key",
                receiverSignals = ReceiverProfile.Signals(model = "Fallback"),
                portIsFallback = true,
                wifiCredentialSource = WifiCredentialSource.ACCESSORY,
            )
        val late =
            endpoint(
                ssid = "ssid-only",
                passphrase = "",
                channel = 0,
                securityType = 0,
                airPlayPort = 7100,
                ipAddresses = listOf("fe80::1"),
                publicKey = "late-key",
                wifiCredentialSource = WifiCredentialSource.KNOWN_SSID,
            )

        val merged = resolver().preferEndpoint(late, fallback)

        assertEquals("trusted-hotspot", merged.ssid)
        assertEquals("trusted-password", merged.passphrase)
        assertEquals(11, merged.channel)
        assertEquals(3, merged.securityType)
        assertEquals(WifiCredentialSource.ACCESSORY, merged.wifiCredentialSource)
        assertEquals(7100, merged.airPlayPort)
        assertFalse(merged.portIsFallback)
        assertEquals(listOf("fe80::1", "10.0.0.1"), merged.ipAddresses)
        assertEquals("late-key", merged.publicKey)
        assertEquals("Fallback", merged.receiverSignals.model)
    }

    @Test
    fun ipv6OnlyEndpointWithPortDoesNotWaitOrUseGatewayFallback() {
        var browserCalls = 0
        var gatewayCalls = 0
        val original = endpoint(airPlayPort = 7000, ipAddresses = listOf("fe80::1%wlan0"))
        val resolver =
            resolver(
                awaitEndpoint = {
                    browserCalls++
                    null
                },
                gatewayCandidates = {
                    gatewayCalls++
                    listOf("192.168.43.1")
                },
            )

        val resolved = resolver.resolveEndpointHost(original, "test", waitMillis = 3_000)

        assertEquals(original, resolved)
        assertEquals(1, browserCalls)
        assertEquals(0, gatewayCalls)
    }

    @Test
    fun gatewayFallbackIsUsedOnlyWhenAllowedAndPrefersIpv4() {
        val original = endpoint(airPlayPort = 0, ipAddresses = emptyList())
        val allowed =
            resolver(
                awaitEndpoint = { null },
                gatewayCandidates = { EndpointHosts.gatewayCandidates(listOf("fe80::1%wlan0", "192.168.43.1")) },
            ).resolveEndpointHost(original, "test", allowGatewayFallback = true, waitMillis = 0)

        assertEquals("192.168.43.1", allowed.ipAddresses.first())
        assertEquals(7000, allowed.airPlayPort)
        assertTrue(allowed.portIsFallback)

        var gatewayCalls = 0
        val denied =
            resolver(
                awaitEndpoint = { null },
                gatewayCandidates = {
                    gatewayCalls++
                    listOf("192.168.43.1")
                },
            ).resolveEndpointHost(original, "test", allowGatewayFallback = false, waitMillis = 0)

        assertEquals(original, denied)
        assertEquals(0, gatewayCalls)
    }

    @Test
    fun inviteWaitTimesOutAndReannouncesOnlyOnce() {
        val clock = FakeClock()
        val reannounced = mutableListOf<String>()
        val resolver = resolver(clock = clock)

        assertFalse(
            resolver.awaitCtrlInvite(
                ssid = "car-hotspot",
                timeoutMillis = 2_500,
                observation = null,
                cancelled = { false },
                inviteCount = { 0 },
                lastInviteAtMillis = { 0L },
                mdnsEndpointFound = { false },
                advertisedAtMillis = { 0L },
                reannounce = { reannounced += it },
            ),
        )
        assertEquals(listOf("car-hotspot"), reannounced)
        assertTrue(clock.current >= 102_500)
    }

    @Test
    fun freshInviteImmediatelyOpensTheAirPlayWindow() {
        val clock = FakeClock()
        val resolver = resolver(clock = clock)

        assertTrue(
            resolver.awaitCtrlInvite(
                ssid = "car-hotspot",
                timeoutMillis = 9_000,
                observation = null,
                cancelled = { false },
                inviteCount = { 1 },
                lastInviteAtMillis = { clock.current - 500 },
                mdnsEndpointFound = { false },
                advertisedAtMillis = { 0L },
                reannounce = {},
            ),
        )
        assertEquals(100_000L, clock.current)
    }

    @Test
    fun cancellationStopsInviteWaitWithoutReannouncing() {
        val clock = FakeClock()
        val resolver = resolver(clock = clock)
        var reannounces = 0

        assertFalse(
            resolver.awaitCtrlInvite(
                ssid = "car-hotspot",
                timeoutMillis = 9_000,
                observation = null,
                cancelled = { true },
                inviteCount = { 0 },
                lastInviteAtMillis = { 0L },
                mdnsEndpointFound = { false },
                advertisedAtMillis = { 0L },
                reannounce = { reannounces++ },
            ),
        )
        assertEquals(0, reannounces)
        assertEquals(100_000L, clock.current)
    }

    @Test
    fun mDnsFallbackWaitsForTheReannounceGracePeriod() {
        val clock = FakeClock()
        val resolver = resolver(clock = clock)
        var reannounces = 0

        assertTrue(
            resolver.awaitCtrlInvite(
                ssid = "car-hotspot",
                timeoutMillis = 8_000,
                observation = null,
                cancelled = { false },
                inviteCount = { 0 },
                lastInviteAtMillis = { 0L },
                mdnsEndpointFound = { true },
                advertisedAtMillis = { 100_000L },
                reannounce = { reannounces++ },
            ),
        )
        assertEquals(1, reannounces)
        assertTrue(clock.current >= 106_000)
    }

    private fun resolver(
        clock: FakeClock = FakeClock(),
        endpointInfo: EndpointBrowserInfo? = null,
        awaitEndpoint: (Long) -> EndpointBrowserInfo? = { endpointInfo },
        gatewayCandidates: () -> List<String> = { emptyList() },
        onResolve: () -> Unit = {},
        log: (String) -> Unit = {},
    ) = EndpointResolver(
        awaitEndpoint = awaitEndpoint,
        gatewayCandidates = gatewayCandidates,
        onResolve = onResolve,
        log = log,
        nowMillis = clock::now,
        sleep = clock::sleep,
    )

    private fun endpoint(
        ssid: String = "car-hotspot",
        passphrase: String = "password",
        channel: Int = 6,
        securityType: Int = 3,
        airPlayPort: Int = 7000,
        deviceIdentifier: String? = null,
        publicKey: String? = null,
        sourceVersion: String? = null,
        ipAddresses: List<String> = emptyList(),
        advertisedFeatures: Long? = null,
        receiverSignals: ReceiverProfile.Signals = ReceiverProfile.Signals(),
        observation: ReceiverObservation? = null,
        portIsFallback: Boolean = false,
        wifiCredentialSource: WifiCredentialSource = WifiCredentialSource.NONE,
    ) = Iap2SenderSession.CarPlayEndpoint(
        ssid = ssid,
        passphrase = passphrase,
        channel = channel,
        securityType = securityType,
        airPlayPort = airPlayPort,
        deviceIdentifier = deviceIdentifier,
        publicKey = publicKey,
        sourceVersion = sourceVersion,
        ipAddresses = ipAddresses,
        advertisedFeatures = advertisedFeatures,
        receiverSignals = receiverSignals,
        observation = observation,
        portIsFallback = portIsFallback,
        wifiCredentialSource = wifiCredentialSource,
    )

    private fun browserInfo(
        host: String?,
        port: Int,
        vararg attributes: Pair<String, String>,
    ) = EndpointBrowserInfo(
        hostAddress = host,
        port = port,
        attributes = attributes.associate { (key, value) -> key to value.toByteArray() },
    )

    private class FakeClock(
        var current: Long = 100_000L,
    ) {
        fun now(): Long = current

        fun sleep(millis: Long) {
            current += millis
        }
    }
}
