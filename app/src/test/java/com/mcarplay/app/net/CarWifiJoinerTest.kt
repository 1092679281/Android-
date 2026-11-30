package com.mcarplay.app.net

import android.net.Network
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CarWifiJoinerTest {
    // The SDK exposes this class but hides its constructor. The mockable Android JAR
    // provides a no-arg stub; these tests use the instance solely as an identity token.
    private fun networkFixture(): Network =
        Network::class.java
            .getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()

    private class FakeLink(
        var verifiedNetwork: Network? = null,
    ) : CarWifiLink {
        override var currentNetwork: Network? = null
            private set
        var bindCalls = 0
        var releaseCalls = 0

        override fun currentWifiNetwork(): Network? = verifiedNetwork

        override fun verifiedWifiNetwork(ssid: String): Network? = verifiedNetwork

        override fun singleWifiNetwork(): Network? = verifiedNetwork

        override fun bindVerifiedNetwork(
            network: Network,
            ssidHint: String?,
        ): Boolean {
            bindCalls++
            currentNetwork = network
            return true
        }

        override fun release() {
            releaseCalls++
            currentNetwork = null
        }
    }

    private class FakeRuntime : CarWifiJoinRuntime {
        var shellReady = true
        var wifiDisabled = false
        var savedIds: List<Int>? = emptyList()
        var forgetResult = CarWifiCommandResult(0, "Forget successful")
        var connectTimeoutMillis = 0L
        val forgottenIds = mutableListOf<Int>()
        var enableResult = CarWifiCommandResult(0, "")
        var connectResult = CarWifiCommandResult(0, "")
        var enableCalls = 0
        var connectCalls = 0
        var currentTime = 0L
        var onConnect: () -> Unit = {}
        val phases = mutableListOf<String>()

        override fun isShellReady(): Boolean = shellReady

        override fun isWifiDisabled(): Boolean = wifiDisabled

        override fun savedNetworkIds(ssid: String): List<Int>? = savedIds

        override fun forgetNetwork(networkId: Int): CarWifiCommandResult {
            forgottenIds += networkId
            return forgetResult
        }

        override fun enableWifi(): CarWifiCommandResult {
            enableCalls++
            if (enableResult.ok) wifiDisabled = false
            return enableResult
        }

        override fun connectNetwork(
            ssid: String,
            passphrase: String,
            securityType: Int,
            timeoutMillis: Long,
        ): CarWifiCommandResult {
            connectCalls++
            connectTimeoutMillis = timeoutMillis
            onConnect()
            return connectResult
        }

        override fun onSilentJoinStarted(ssid: String) {
            phases += "join:$ssid"
        }

        override fun onWaitingForCarSsid(ssid: String) {
            phases += "wait:$ssid"
        }

        override fun formatWifiForLog(ssid: String?): String = if (ssid == null) "WiFi（未连接）" else "WiFi（SSID 已读取）"

        override fun uptimeMillis(): Long = currentTime

        override fun sleep(millis: Long) {
            currentTime += millis
        }
    }

    private fun joiner(
        link: FakeLink?,
        runtime: FakeRuntime = FakeRuntime(),
        currentSsid: () -> String? = { "Car-A" },
        state: CarWifiState = CarWifiState(),
        messages: MutableList<String> = mutableListOf(),
        failures: MutableList<String> = mutableListOf(),
    ) = CarWifiJoiner(
        link = { link },
        state = state,
        guard = HandoffWifiGuard(),
        runtime = runtime,
        currentWifiSsid = currentSsid,
        log = messages::add,
        onBound = { _, _ -> },
        onBindFailed = failures::add,
    )

    @Test
    fun missingVerifiedHandleNeverFallsBackToWildcardBinding() {
        val link = FakeLink()
        val state = CarWifiState()
        val messages = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val joiner = joiner(link, state = state, messages = messages, failures = failures)

        val bound = joiner.bindCarWifiAndRegister("Car-A")

        assertFalse(bound)
        assertEquals(0, link.bindCalls)
        assertEquals(0, link.releaseCalls)
        assertNull(state.boundSsid)
        assertEquals(listOf("Car-A"), failures)
        assertTrue(messages.any { it.contains("不发起通配绑定") })
    }

    @Test
    fun cancellationPreventsBindingAndFailureUi() {
        val link = FakeLink()
        val runtime = FakeRuntime()
        val failures = mutableListOf<String>()
        val joiner = joiner(link, runtime = runtime, failures = failures)

        val bound = joiner.bindCarWifiAndRegister("Car-A", isCancelled = { true })

        assertFalse(bound)
        assertEquals(0, link.bindCalls)
        assertEquals(0, link.releaseCalls)
        assertEquals(0, runtime.enableCalls)
        assertEquals(0, runtime.connectCalls)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun absentLinkIsNotTreatedAsSuccessfulBinding() {
        val failures = mutableListOf<String>()
        val joiner = joiner(link = null, failures = failures)

        assertNull(joiner.verifiedWifiNetworkFor("Car-A"))
        assertFalse(joiner.bindCarWifiAndRegister("Car-A"))
        assertEquals(listOf("Car-A"), failures)
    }

    @Test
    fun silentJoinWaitsForExactSsidThenBindsOnlyTheVerifiedHandle() {
        val network = networkFixture()
        val link = FakeLink(verifiedNetwork = network)
        val runtime = FakeRuntime()
        var currentSsid: String? = "Home-WiFi"
        runtime.onConnect = { currentSsid = "Car-A" }
        val state = CarWifiState()
        val joiner = joiner(link, runtime, currentSsid = { currentSsid }, state = state)

        val result = joiner.joinSilently("Car-A", "secret", 2)

        assertSame(network, (result as WifiCarPlayConnector.JoinResult.Joined).network)
        assertEquals(1, runtime.connectCalls)
        assertEquals(1, link.bindCalls)
        assertEquals("Car-A", state.boundSsid)
        assertEquals(listOf("join:Car-A"), runtime.phases)
    }

    @Test
    fun alreadyConnectedTargetSkipsSystemConnectCommand() {
        val network = networkFixture()
        val link = FakeLink(verifiedNetwork = network)
        val runtime = FakeRuntime()
        val joiner = joiner(link, runtime)

        val result = joiner.joinSilently("Car-A", "secret", 2)

        assertSame(network, (result as WifiCarPlayConnector.JoinResult.Joined).network)
        assertEquals(0, runtime.connectCalls)
        assertEquals(1, link.bindCalls)
    }

    @Test
    fun failedShellJoinNeverAttemptsNetworkBinding() {
        val link = FakeLink(verifiedNetwork = networkFixture())
        val runtime =
            FakeRuntime().apply {
                connectResult = CarWifiCommandResult(1, "permission denied")
            }
        val joiner = joiner(link, runtime, currentSsid = { "Home-WiFi" })

        val result = joiner.joinSilently("Car-A", "secret", 2)

        assertEquals(WifiCarPlayConnector.JoinResult.Unavailable, result)
        assertEquals(1, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun cancellationBeforeSilentJoinPreventsShellCommands() {
        val link = FakeLink(verifiedNetwork = networkFixture())
        val runtime = FakeRuntime()
        val joiner = joiner(link, runtime)

        val result = joiner.joinSilently("Car-A", "secret", 2, isCancelled = { true })

        assertEquals(WifiCarPlayConnector.JoinResult.Unavailable, result)
        assertEquals(0, runtime.enableCalls)
        assertEquals(0, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun cancellationAfterShellConnectPreventsNetworkBinding() {
        val link = FakeLink(verifiedNetwork = networkFixture())
        val runtime = FakeRuntime()
        var currentSsid: String? = "Home-WiFi"
        var cancelled = false
        runtime.onConnect = {
            currentSsid = "Car-A"
            cancelled = true
        }
        val joiner = joiner(link, runtime, currentSsid = { currentSsid })

        val result = joiner.joinSilently("Car-A", "secret", 2, isCancelled = { cancelled })

        assertEquals(WifiCarPlayConnector.JoinResult.Unavailable, result)
        assertEquals(1, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun silentJoinTimeoutDoesNotBindAnotherWifi() {
        val link = FakeLink(verifiedNetwork = networkFixture())
        val runtime = FakeRuntime()
        val joiner = joiner(link, runtime, currentSsid = { "Home-WiFi" })

        val result = joiner.joinSilently("Car-A", "secret", 2)

        assertEquals(WifiCarPlayConnector.JoinResult.Unavailable, result)
        assertEquals(25_000L, runtime.currentTime)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun missingVerifiedHandleAfterSilentJoinNeverBindsWildcardNetwork() {
        val link = FakeLink()
        val runtime = FakeRuntime()
        var currentSsid: String? = "Home-WiFi"
        runtime.onConnect = { currentSsid = "Car-A" }
        val messages = mutableListOf<String>()
        val joiner = joiner(link, runtime, currentSsid = { currentSsid }, messages = messages)

        val result = joiner.joinSilently("Car-A", "secret", 2)

        assertEquals(WifiCarPlayConnector.JoinResult.Unavailable, result)
        assertEquals(1, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
        assertTrue(messages.any { it.contains("不发起通配绑定") })
    }

    @Test
    fun wifiEnableFailureStopsBeforeConnectNetwork() {
        val link = FakeLink(verifiedNetwork = networkFixture())
        val runtime =
            FakeRuntime().apply {
                wifiDisabled = true
                enableResult = CarWifiCommandResult(1, "not authorized")
            }
        val joiner = joiner(link, runtime)

        val result = joiner.joinSilently("Car-A", "secret", 2)

        assertEquals(WifiCarPlayConnector.JoinResult.Unavailable, result)
        assertEquals(1, runtime.enableCalls)
        assertEquals(0, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun quickFallbackOnlyBindsVerifiedMatchingWifi() {
        val state = CarWifiState()
        val network = networkFixture()
        val link = FakeLink(verifiedNetwork = network)
        val runtime = FakeRuntime()
        var currentSsid = "Home-WiFi"
        val joiner = joiner(link, runtime, { currentSsid }, state)

        assertNull(joiner.quickSpecifierFallback("Car-A") { false })
        currentSsid = "Car-A"
        assertNull(joiner.quickSpecifierFallback("Car-A") { true })
        assertSame(network, joiner.quickSpecifierFallback("Car-A") { false })
        assertEquals("Car-A", state.boundSsid)
        assertEquals(1, link.bindCalls)
        assertEquals(0, runtime.connectCalls)
    }

    @Test
    fun unknownSavedListPreventsDeepFallbackFromChangingSystemWifi() {
        val link = FakeLink()
        val runtime = FakeRuntime().apply { savedIds = null }
        val state = CarWifiState()
        val joiner = joiner(link, runtime, state = state)

        assertNull(joiner.deepSpecifierFallback("Car-A", "secret") { false })

        assertEquals(0, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
        assertNull(state.takeShellFallbackForCleanup())
    }

    @Test
    fun deepFallbackNeverRegistersAPreviouslySavedNetworkForCleanup() {
        val network = networkFixture()
        val runtime =
            FakeRuntime().apply {
                savedIds = listOf(17)
                connectResult = CarWifiCommandResult(0, "Connection initiated")
            }
        val state = CarWifiState()
        val joiner = joiner(FakeLink(verifiedNetwork = network), runtime, state = state)

        assertSame(network, joiner.deepSpecifierFallback("Car-A", "secret") { false })

        assertEquals(10_000L, runtime.connectTimeoutMillis)
        assertNull(state.takeShellFallbackForCleanup())
    }

    @Test
    fun cancelledDeepFallbackStillRecordsAConfirmedNewNetwork() {
        val state = CarWifiState()
        val link = FakeLink()
        var cancelled = false
        val runtime =
            FakeRuntime().apply {
                connectResult = CarWifiCommandResult(0, "Connection initiated ")
                onConnect = {
                    savedIds = listOf(42)
                    cancelled = true
                }
            }
        val joiner = joiner(link, runtime, state = state)

        assertNull(joiner.deepSpecifierFallback("Car-A", "secret") { cancelled })

        assertEquals(CarWifiState.FallbackNetwork("Car-A", 42), state.takeShellFallbackForCleanup())
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun unexpectedShellResponseNeverRegistersAutomaticCleanup() {
        val state = CarWifiState()
        val link = FakeLink(verifiedNetwork = networkFixture())
        val runtime =
            FakeRuntime().apply {
                connectResult = CarWifiCommandResult(0, "Connection failed")
                onConnect = { savedIds = listOf(42) }
            }
        val joiner = joiner(link, runtime, state = state)

        assertNull(joiner.deepSpecifierFallback("Car-A", "secret") { false })

        assertNull(state.takeShellFallbackForCleanup())
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun cleanupOnlyForgetsTheConfirmedNetworkId() {
        val runtime = FakeRuntime()
        val joiner = joiner(FakeLink(), runtime)
        val network = CarWifiState.FallbackNetwork("Car-A", 42)

        runtime.savedIds = listOf(43)
        joiner.cleanupSpecifierFallback(network)
        runtime.savedIds = listOf(42, 43)
        joiner.cleanupSpecifierFallback(network)
        runtime.savedIds = null
        joiner.cleanupSpecifierFallback(network)
        assertTrue(runtime.forgottenIds.isEmpty())
        runtime.savedIds = listOf(42)
        joiner.cleanupSpecifierFallback(network)
        assertEquals(listOf(42), runtime.forgottenIds)
    }

    @Test
    fun cleanupDoesNotReportSuccessWhenShellRejectsTheForget() {
        val runtime =
            FakeRuntime().apply {
                savedIds = listOf(42)
                forgetResult = CarWifiCommandResult(0, "Forget failed")
            }
        val messages = mutableListOf<String>()
        val joiner = joiner(FakeLink(), runtime, messages = messages)

        joiner.cleanupSpecifierFallback(CarWifiState.FallbackNetwork("Car-A", 42))

        assertTrue(messages.any { "ok=false" in it })
    }

    @Test
    fun settingsWaitReadsAfterFiveSecondsAndTimesOutAtTwoMinutes() {
        val runtime = FakeRuntime()
        val samples = mutableListOf<Long>()
        val link = FakeLink()
        val joiner =
            joiner(link, runtime, currentSsid = {
                samples += runtime.currentTime
                "Car-A-Guest"
            })

        val result =
            joiner.waitForManualWifi(
                "Car-A",
                CarWifiJoiner.ManualWifiWait.USER_SETTINGS,
                isCancelled = { false },
            )

        assertEquals(CarWifiJoiner.ManualWifiResult.TIMED_OUT, result)
        assertEquals((5_000L..120_000L step 5_000L).toList(), samples)
        assertEquals(0, runtime.connectCalls)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun endpointWaitReadsImmediatelyAndStopsAtFortyFiveSeconds() {
        val runtime = FakeRuntime()
        val samples = mutableListOf<Long>()
        val hints = mutableListOf<Long>()
        val joiner =
            joiner(FakeLink(), runtime, currentSsid = {
                samples += runtime.currentTime
                null
            })

        val result =
            joiner.waitForManualWifi(
                "Car-A",
                CarWifiJoiner.ManualWifiWait.ENDPOINT,
                isCancelled = { false },
            ) { hints += runtime.currentTime }

        assertEquals(CarWifiJoiner.ManualWifiResult.TIMED_OUT, result)
        assertEquals((0L..44_000L step 1_000L).toList(), samples)
        assertEquals((6_000L..42_000L step 6_000L).toList(), hints)
        assertEquals(45_000L, runtime.currentTime)
    }

    @Test
    fun endpointWaitReportsExactMatchWithoutBindingAnUnverifiedHandle() {
        val runtime = FakeRuntime()
        val link = FakeLink(verifiedNetwork = null)
        val joiner =
            joiner(link, runtime, currentSsid = {
                if (runtime.currentTime < 2_000L) "Car-A-Guest" else "Car-A"
            })

        val result = joiner.waitForManualWifi("Car-A", CarWifiJoiner.ManualWifiWait.ENDPOINT, isCancelled = { false })

        assertEquals(CarWifiJoiner.ManualWifiResult.MATCHED, result)
        assertEquals(2_000L, runtime.currentTime)
        assertEquals(0, link.bindCalls)
    }

    @Test
    fun cancellationDuringSettingsDelayPreventsReadingWifi() {
        val runtime = FakeRuntime()
        val joiner = joiner(FakeLink(), runtime, currentSsid = { error("Cancelled wait must not sample Wi-Fi") })

        val result =
            joiner.waitForManualWifi(
                "Car-A",
                CarWifiJoiner.ManualWifiWait.USER_SETTINGS,
                isCancelled = { runtime.currentTime >= 5_000L },
            )

        assertEquals(CarWifiJoiner.ManualWifiResult.CANCELLED, result)
    }

    @Test
    fun cancellationDuringSsidReadSuppressesBothMatchAndSettingsHint() {
        for (observed in listOf("Car-A", "Home-Wifi")) {
            val runtime = FakeRuntime()
            var cancelled = false
            val joiner =
                joiner(FakeLink(), runtime, currentSsid = {
                    runtime.currentTime += 6_000L
                    cancelled = true
                    observed
                })

            val result =
                joiner.waitForManualWifi(
                    "Car-A",
                    CarWifiJoiner.ManualWifiWait.ENDPOINT,
                    isCancelled = { cancelled },
                ) { error("Cancelled wait must not open WLAN settings") }

            assertEquals(CarWifiJoiner.ManualWifiResult.CANCELLED, result)
        }
    }

    @Test
    fun manualWaitMatchesQuotedSsidFromAndroidWifiInfo() {
        val runtime = FakeRuntime()
        val joiner = joiner(FakeLink(), runtime, currentSsid = { "\"Car-A\"" })

        val result =
            joiner.waitForManualWifi(
                "Car-A",
                CarWifiJoiner.ManualWifiWait.USER_SETTINGS,
                isCancelled = { false },
            )

        assertEquals(CarWifiJoiner.ManualWifiResult.MATCHED, result)
        assertEquals(5_000L, runtime.currentTime)
    }

    @Test
    fun lateEndpointArrivingDuringManualConfirmationWinsBeforeBinding() {
        val network = networkFixture()
        val link = FakeLink(verifiedNetwork = network)
        val runtime = FakeRuntime()
        var pendingChecks = 0
        var confirmationCalls = 0
        val joiner = joiner(link, runtime)

        val result =
            joiner.waitForKnownWifi(
                ssid = "Car-A",
                isCancelled = { false },
                onPendingEndpoint = { ++pendingChecks == 3 },
                onTargetMatched = {
                    confirmationCalls++
                    CarWifiJoiner.KnownWifiWaitDecision.Bind(it, network)
                },
                onUnknownCurrent = { _, _ -> error("Known SSID must not ask unknown-network confirmation") },
                timeoutMillis = 10_000L,
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.HANDOFF_TAKEN, result)
        assertEquals(1, confirmationCalls)
        assertEquals(3, pendingChecks)
        assertEquals(0, link.bindCalls)
        assertNull(link.currentNetwork)
    }

    @Test
    fun lateEndpointIsRecheckedAtTheManualWaitTimeoutBoundary() {
        val runtime = FakeRuntime()
        var pendingChecks = 0
        val joiner = joiner(FakeLink(), runtime, currentSsid = { "Home-WiFi" })

        val result =
            joiner.waitForKnownWifi(
                ssid = "Car-A",
                isCancelled = { false },
                onPendingEndpoint = { ++pendingChecks == 3 },
                onTargetMatched = { error("Mismatched SSID must not bind") },
                onUnknownCurrent = { _, _ -> error("Readable non-matching SSID must not prompt") },
                timeoutMillis = 1_000L,
                pollMillis = 1_000L,
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.HANDOFF_TAKEN, result)
        assertEquals(3, pendingChecks)
        assertEquals(1_000L, runtime.currentTime)
    }

    @Test
    fun cancellationDoesNotConsumeLateEndpointOrReadSsid() {
        val runtime = FakeRuntime()
        var pendingChecks = 0
        val joiner =
            joiner(
                FakeLink(),
                runtime,
                currentSsid = { error("Cancelled manual wait must not read SSID") },
            )

        val result =
            joiner.waitForKnownWifi(
                ssid = "Car-A",
                isCancelled = { true },
                onPendingEndpoint = {
                    pendingChecks++
                    true
                },
                onTargetMatched = { error("Cancelled wait must not prompt or bind") },
                onUnknownCurrent = { _, _ -> error("Cancelled wait must not prompt or bind") },
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.CANCELLED, result)
        assertEquals(0, pendingChecks)
        assertEquals(0L, runtime.currentTime)
    }

    @Test
    fun unreadableCurrentNetworkPromptsOnceAfterEightSecondsThenKeepsWaiting() {
        val runtime = FakeRuntime()
        val confirmationTimes = mutableListOf<Long>()
        val joiner = joiner(FakeLink(), runtime, currentSsid = { null })

        val result =
            joiner.waitForKnownWifi(
                ssid = null,
                isCancelled = { false },
                onTargetMatched = { error("Unknown target must not use exact-SSID callback") },
                onUnknownCurrent = { _, _ ->
                    confirmationTimes += runtime.currentTime
                    CarWifiJoiner.KnownWifiWaitDecision.Continue
                },
                timeoutMillis = 10_000L,
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.TIMED_OUT, result)
        assertEquals(listOf(8_000L), confirmationTimes)
        assertEquals(10_000L, runtime.currentTime)
    }

    @Test
    fun knownWifiWaitKeepsWaitingAfterNegativeConfirmationAndBindsOnNextMatch() {
        val network = networkFixture()
        val link = FakeLink(verifiedNetwork = network)
        val runtime = FakeRuntime()
        var confirmations = 0
        val joiner = joiner(link, runtime)

        val result =
            joiner.waitForKnownWifi(
                ssid = "Car-A",
                isCancelled = { false },
                onTargetMatched = {
                    confirmations++
                    if (confirmations == 1) {
                        CarWifiJoiner.KnownWifiWaitDecision.Continue
                    } else {
                        CarWifiJoiner.KnownWifiWaitDecision.Bind(it, network)
                    }
                },
                onUnknownCurrent = { _, _ -> error("Known matching SSID must not use unknown callback") },
                timeoutMillis = 5_000L,
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.BOUND, result)
        assertEquals(2, confirmations)
        assertEquals(1, link.bindCalls)
        assertEquals(1_000L, runtime.currentTime)
    }

    @Test
    fun unknownWifiSentinelTriggersCurrentNetworkConfirmationInsteadOfWaitingBlindly() {
        val runtime = FakeRuntime()
        val confirmationTimes = mutableListOf<Long>()
        val joiner = joiner(FakeLink(), runtime, currentSsid = { "<unknown ssid>" })

        val result =
            joiner.waitForKnownWifi(
                ssid = "Car-A",
                isCancelled = { false },
                onTargetMatched = { error("Unknown SSID must not be treated as a match") },
                onUnknownCurrent = { _, _ ->
                    confirmationTimes += runtime.currentTime
                    CarWifiJoiner.KnownWifiWaitDecision.Stop
                },
                timeoutMillis = 20_000L,
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.STOPPED, result)
        assertEquals(listOf(8_000L), confirmationTimes)
    }

    @Test
    fun unreadableCurrentNetworkRepromptsAfterRetryIntervalAndCanBindLater() {
        val network = networkFixture()
        val link = FakeLink(verifiedNetwork = network)
        val runtime = FakeRuntime()
        val confirmationTimes = mutableListOf<Long>()
        val joiner = joiner(link, runtime, currentSsid = { null })

        val result =
            joiner.waitForKnownWifi(
                ssid = "Car-A",
                isCancelled = { false },
                onTargetMatched = { error("Unreadable SSID must not trigger exact match") },
                onUnknownCurrent = { _, target ->
                    confirmationTimes += runtime.currentTime
                    if (confirmationTimes.size == 1) {
                        CarWifiJoiner.KnownWifiWaitDecision.Continue
                    } else {
                        CarWifiJoiner.KnownWifiWaitDecision.Bind(target!!, network)
                    }
                },
                timeoutMillis = 40_000L,
            )

        assertEquals(CarWifiJoiner.KnownWifiWaitResult.BOUND, result)
        assertEquals(listOf(8_000L, 28_000L), confirmationTimes)
        assertEquals(1, link.bindCalls)
    }
}
