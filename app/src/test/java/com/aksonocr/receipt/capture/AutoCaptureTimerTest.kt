package com.aksonocr.receipt.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureTimerTest {

    private var now = 0L

    private fun timer(holdMillis: Long = 3000L) = AutoCaptureTimer(holdMillis) { now }

    @Test
    fun `a passing frame starts the countdown but does not fire`() {
        val state = timer().onFrame(true)
        assertTrue(state.ready)
        assertFalse(state.triggered)
        assertEquals(3000L, state.remainingMillis)
        assertEquals(0f, state.progress, 0.001f)
    }

    @Test
    fun `holding still for the hold time fires exactly once`() {
        val timer = timer()
        now = 1000L
        timer.onFrame(true)
        now = 3000L
        assertFalse(timer.onFrame(true).triggered)
        now = 4000L
        val state = timer.onFrame(true)
        assertTrue(state.triggered)
        assertEquals(0L, state.remainingMillis)
        assertEquals(1f, state.progress, 0.001f)
    }

    @Test
    fun `a rejected frame restarts the countdown`() {
        val timer = timer()
        now = 0L
        timer.onFrame(true)
        now = 2500L
        timer.onFrame(true)
        now = 2600L
        val rejected = timer.onFrame(false)
        assertFalse(rejected.triggered)
        assertEquals(0f, rejected.progress, 0.001f)
        now = 2700L
        val state = timer.onFrame(true)
        assertFalse(state.triggered)
        assertEquals(3000L, state.remainingMillis)
    }

    @Test
    fun `reset starts a fresh countdown after a capture`() {
        val timer = timer()
        now = 0L
        timer.onFrame(true)
        now = 3000L
        assertTrue(timer.onFrame(true).triggered)
        timer.reset()
        now = 3100L
        val state = timer.onFrame(true)
        assertFalse(state.triggered)
        assertEquals(3000L, state.remainingMillis)
    }

    @Test
    fun `progress grows linearly with the elapsed time`() {
        val timer = timer(2000L)
        now = 0L
        timer.onFrame(true)
        now = 1000L
        val state = timer.onFrame(true)
        assertEquals(0.5f, state.progress, 0.001f)
        assertEquals(1000L, state.remainingMillis)
    }

    @Test
    fun `the off state never fires`() {
        val state = AutoCaptureTimer.off()
        assertFalse(state.ready)
        assertFalse(state.triggered)
        assertEquals(0f, state.progress, 0.001f)
    }
}
