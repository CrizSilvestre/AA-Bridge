package dev.caraalink.turbo

import dev.caraalink.turbo.TurboCalibration.Candidate
import dev.caraalink.turbo.TurboCalibration.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TurboCalibrationTest {
    @Test
    fun `pulling car only varies bitrate`() {
        val list = TurboCalibration.candidates(pushMode = false, carKbps = 6_000)
        assertEquals(listOf(30), list.map { it.fps }.distinct())
        assertEquals(listOf(6_000, 4_000, 2_500), list.map { it.bitrateKbps })
    }

    @Test
    fun `pushing car tries 60 and 30 fps`() {
        val list = TurboCalibration.candidates(pushMode = true, carKbps = 8_000)
        assertEquals(8, list.size)
        assertEquals(setOf(60, 30), list.map { it.fps }.toSet())
    }

    @Test
    fun `least lag wins`() {
        val fast = Result(Candidate(4_000, 60), fps = 58f, encodeMs = 6f, linkMs = 10f, dropped = 0)
        val slow = Result(Candidate(8_000, 60), fps = 50f, encodeMs = 9f, linkMs = 60f, dropped = 3)
        assertEquals(fast, TurboCalibration.pickBest(listOf(slow, fast)))
    }

    @Test
    fun `near tie prefers the sharper bitrate`() {
        val low = Result(Candidate(2_500, 30), fps = 30f, encodeMs = 5f, linkMs = 10f, dropped = 0)
        val high = Result(Candidate(6_000, 30), fps = 30f, encodeMs = 6f, linkMs = 11f, dropped = 0)
        assertEquals(high, TurboCalibration.pickBest(listOf(low, high)))
    }

    @Test
    fun `no results gives nothing`() = assertNull(TurboCalibration.pickBest(emptyList()))
}
