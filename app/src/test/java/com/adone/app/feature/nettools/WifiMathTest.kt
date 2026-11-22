package com.adone.app.feature.nettools

import com.adone.app.feature.nettools.domain.ScanThrottle
import com.adone.app.feature.nettools.domain.WifiBand
import com.adone.app.feature.nettools.domain.WifiMath
import com.adone.app.feature.nettools.domain.WifiNet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiMathTest {

    private fun net(channel: Int, rssi: Int, band: WifiBand = WifiBand.GHZ_2_4, connected: Boolean = false, width: Int = 20, center: Int = 0) =
        WifiNet("net$channel", "02:00:00:00:00:%02x".format(channel and 0xFF), rssi, WifiMath.frequency(band, channel)!!, width, center, connected = connected)

    @Test fun channelNumbers() {
        assertEquals(1, WifiMath.channel(2412))
        assertEquals(6, WifiMath.channel(2437))
        assertEquals(11, WifiMath.channel(2462))
        assertEquals(13, WifiMath.channel(2472))
        assertEquals(14, WifiMath.channel(2484))
        assertEquals(36, WifiMath.channel(5180))
        assertEquals(149, WifiMath.channel(5745))
        assertEquals(165, WifiMath.channel(5825))
        assertEquals(1, WifiMath.channel(5955))
        assertEquals(2, WifiMath.channel(5935))
        assertEquals(37, WifiMath.channel(6135))
        assertNull(WifiMath.channel(2413))
        assertNull(WifiMath.channel(1000))
        assertNull(WifiMath.channel(0))
        assertNull(WifiMath.channel(-5))
        assertNull(WifiMath.channel(Int.MAX_VALUE))
    }

    @Test fun bandsAndFrequencies() {
        assertEquals(WifiBand.GHZ_2_4, WifiMath.band(2437))
        assertEquals(WifiBand.GHZ_5, WifiMath.band(5180))
        assertEquals(WifiBand.GHZ_6, WifiMath.band(5975))
        assertEquals(WifiBand.OTHER, WifiMath.band(60480))
        assertEquals(2437, WifiMath.frequency(WifiBand.GHZ_2_4, 6))
        assertEquals(2484, WifiMath.frequency(WifiBand.GHZ_2_4, 14))
        assertEquals(5180, WifiMath.frequency(WifiBand.GHZ_5, 36))
        assertEquals(5955, WifiMath.frequency(WifiBand.GHZ_6, 1))
        assertNull(WifiMath.frequency(WifiBand.GHZ_2_4, 15))
        assertNull(WifiMath.frequency(WifiBand.OTHER, 1))
        for (ch in 1..13) assertEquals(ch, WifiMath.channel(WifiMath.frequency(WifiBand.GHZ_2_4, ch)!!))
        for (ch in WifiMath.CANDIDATES_5) assertEquals(ch, WifiMath.channel(WifiMath.frequency(WifiBand.GHZ_5, ch)!!))
    }

    @Test fun signal() {
        assertEquals(1f, WifiMath.signalFraction(-35), 1e-6f)
        assertEquals(1f, WifiMath.signalFraction(-10), 1e-6f)
        assertEquals(0f, WifiMath.signalFraction(-95), 1e-6f)
        assertEquals(0f, WifiMath.signalFraction(-127), 1e-6f)
        assertEquals(0.5f, WifiMath.signalFraction(-65), 1e-6f)
        assertEquals("Excellent", WifiMath.quality(-45))
        assertEquals("Good", WifiMath.quality(-60))
        assertEquals("Fair", WifiMath.quality(-67))
        assertEquals("Weak", WifiMath.quality(-80))
        assertEquals("Very weak", WifiMath.quality(-90))
    }

    @Test fun securityFromCapabilities() {
        assertEquals("WPA2", WifiMath.security("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS][WPS]"))
        assertEquals("WPA3", WifiMath.security("[RSN-SAE-CCMP][ESS][MFPR][MFPC]"))
        assertEquals("WPA2/WPA3", WifiMath.security("[WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][ESS]"))
        assertEquals("Enterprise (802.1X)", WifiMath.security("[RSN-EAP/SHA1-CCMP][ESS]"))
        assertEquals("Open, encrypted (OWE)", WifiMath.security("[RSN-OWE-CCMP][ESS]"))
        assertEquals("WPA (outdated)", WifiMath.security("[WPA-PSK-TKIP][ESS]"))
        assertEquals("WEP (broken)", WifiMath.security("[WEP][ESS]"))
        assertEquals("Open", WifiMath.security("[ESS]"))
        assertEquals("Open", WifiMath.security(""))
    }

    @Test fun occupiedSpectrum() {
        assertEquals(2426 to 2448, WifiMath.span(net(6, -50)))
        // An 80 MHz network is centred between its four 20 MHz channels, not on its primary one.
        assertEquals(5170 to 5250, WifiMath.span(net(36, -50, WifiBand.GHZ_5, width = 80, center = 5210)))
        // Without a centre frequency a wide network is drawn as 20 MHz on its primary channel.
        assertEquals(5170 to 5190, WifiMath.span(net(36, -50, WifiBand.GHZ_5, width = 80)))
        assertEquals(1.0, WifiMath.overlap(net(1, -50), 2412), 1e-9)
        assertEquals(0.0, WifiMath.overlap(net(1, -50), 2437), 1e-9)
        assertEquals(0.55, WifiMath.overlap(net(3, -50), 2412), 1e-9)
        assertEquals(0.3, WifiMath.overlap(net(3, -50), 2437), 1e-9)
        assertEquals(1.0, WifiMath.overlap(net(36, -50, WifiBand.GHZ_5, width = 80, center = 5210), 5240), 1e-9)
        assertEquals(0.0, WifiMath.overlap(net(36, -50, WifiBand.GHZ_5, width = 80, center = 5210), 5745), 1e-9)
    }

    @Test fun recommendsTheEmptyChannel() {
        val nets = listOf(net(1, -45), net(1, -60), net(1, -70), net(6, -50), net(6, -72))
        val advice = WifiMath.recommend(nets, WifiBand.GHZ_2_4)!!
        assertEquals(11, advice.channel)
        assertEquals(0, advice.overlapping)
        assertNull(advice.current)
        assertTrue(advice.text, advice.text.startsWith("Channel 11 is the least crowded"))
        assertEquals(mapOf(1 to 3, 6 to 2), WifiMath.occupancy(nets, WifiBand.GHZ_2_4))
        assertEquals(3, WifiMath.overlapping(nets, WifiBand.GHZ_2_4, 1))
    }

    @Test fun strongNeighboursCountMoreThanFaintOnes() {
        // Channel 1 has one strong neighbour, channel 6 three barely audible ones, channel 11 two medium ones.
        val nets = listOf(net(1, -40), net(6, -93), net(6, -94), net(6, -92), net(11, -60), net(11, -62))
        assertEquals(6, WifiMath.recommend(nets, WifiBand.GHZ_2_4)!!.channel)
        assertTrue(WifiMath.score(nets, WifiBand.GHZ_2_4, 1) > WifiMath.score(nets, WifiBand.GHZ_2_4, 6))
    }

    @Test fun ownNetworkIsNotCountedAgainstItsChannel() {
        val nets = listOf(net(1, -50), net(1, -60), net(11, -55), net(6, -40, connected = true))
        val advice = WifiMath.recommend(nets, WifiBand.GHZ_2_4)!!
        assertEquals(6, advice.channel)
        assertEquals(6, advice.current)
        assertTrue(advice.text, advice.text.contains("already on the least crowded"))

        val crowded = listOf(net(6, -40, connected = true), net(6, -45), net(6, -50), net(1, -80))
        val move = WifiMath.recommend(crowded, WifiBand.GHZ_2_4)!!
        assertEquals(11, move.channel)
        assertTrue(move.text, move.text.contains("less crowded than your current channel 6"))
    }

    @Test fun overlappingChannelsDisturbTheirNeighbours() {
        // A network on channel 3 sits between 1 and 6 and spoils both; 11 stays clean.
        val nets = listOf(net(3, -45), net(4, -50))
        assertEquals(11, WifiMath.recommend(nets, WifiBand.GHZ_2_4)!!.channel)
        assertTrue(WifiMath.score(nets, WifiBand.GHZ_2_4, 1) > 0.0)
        assertTrue(WifiMath.score(nets, WifiBand.GHZ_2_4, 6) > 0.0)
        assertEquals(0.0, WifiMath.score(nets, WifiBand.GHZ_2_4, 11), 1e-9)
    }

    @Test fun fiveGigahertz() {
        val nets = listOf(
            net(36, -50, WifiBand.GHZ_5, width = 80, center = 5210),   // covers 36 to 48
            net(149, -70, WifiBand.GHZ_5),
            net(6, -40),                                                // other band: ignored
        )
        val advice = WifiMath.recommend(nets, WifiBand.GHZ_5)!!
        assertEquals(153, advice.channel)
        assertEquals(0, advice.overlapping)
        assertEquals(mapOf(36 to 1, 149 to 1), WifiMath.occupancy(nets, WifiBand.GHZ_5))
    }

    @Test fun nothingToRecommendWithoutNetworks() {
        assertNull(WifiMath.recommend(emptyList(), WifiBand.GHZ_2_4))
        assertNull(WifiMath.recommend(listOf(net(6, -40)), WifiBand.GHZ_5))
        assertNull(WifiMath.recommend(listOf(net(1, -40, WifiBand.GHZ_6)), WifiBand.GHZ_6))
        assertNull(WifiMath.recommend(listOf(net(6, -40)), WifiBand.OTHER))
        // Results with impossible values (a broken driver) do not break the arithmetic.
        val broken = listOf(WifiNet("x", "y", Int.MIN_VALUE, 2437, widthMhz = -5, centerFrequency = -1), WifiNet("z", "w", 999, 0))
        assertEquals(1, WifiMath.recommend(broken, WifiBand.GHZ_2_4)!!.channel)
    }

    @Test fun scanThrottle() {
        assertEquals(0L, ScanThrottle.waitMs(emptyList(), 1000))
        assertEquals(0L, ScanThrottle.waitMs(listOf(0, 10_000, 20_000), 30_000))
        // Four scans in the window: the next one has to wait until the oldest is two minutes old.
        assertEquals(80_000L, ScanThrottle.waitMs(listOf(0, 10_000, 20_000, 30_000), 40_000))
        assertEquals(1L, ScanThrottle.waitMs(listOf(0, 10_000, 20_000, 30_000), 119_999))
        assertEquals(0L, ScanThrottle.waitMs(listOf(0, 10_000, 20_000, 30_000), 120_000))
        assertEquals(0L, ScanThrottle.waitMs(listOf(0, 10_000, 20_000, 30_000), 121_000))
        // Five in the window: the second oldest decides.
        assertEquals(90_000L, ScanThrottle.waitMs(listOf(0, 10_000, 20_000, 30_000, 35_000), 40_000))
        // Order does not matter, and times in the future (a clock that jumped) are ignored.
        assertEquals(80_000L, ScanThrottle.waitMs(listOf(30_000, 0, 20_000, 10_000), 40_000))
        assertEquals(0L, ScanThrottle.waitMs(listOf(50_000, 60_000, 70_000, 80_000), 40_000))
    }
}
