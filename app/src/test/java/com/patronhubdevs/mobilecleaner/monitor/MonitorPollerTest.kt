package com.patronhubdevs.mobilecleaner.monitor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-06: polling happens only while auto-refresh is on AND the screen is STARTED; no repository reads while stopped. */
class MonitorPollerTest {
    private class Rig(val readOnce: suspend (Rig) -> Unit = {}) {
        var reads = 0
        val ticks = Channel<Unit>(Channel.UNLIMITED) // one tick releases one inter-poll pause
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val poller = MonitorPoller(scope, 3_000, pause = { ticks.receive() }) { reads++; readOnce(this) }
        fun tick(n: Int = 1) = repeat(n) { ticks.trySend(Unit) }
        /** Ticks sent while stopped are not real time passing; drop them before resuming. */
        fun drain() { while (ticks.tryReceive().isSuccess) { } }
        fun close() = scope.cancel()
    }

    @Test fun noReadsUntilBothAutoRefreshAndForegroundHold() {
        val r = Rig()
        r.poller.setAutoRefresh(true)
        r.tick(3)
        assertEquals("auto-refresh on but never started", 0, r.reads)
        val r2 = Rig()
        r2.poller.setForeground(true); r2.tick(3)
        assertEquals("foreground but auto-refresh off", 0, r2.reads)
        assertFalse(r.poller.isPolling || r2.poller.isPolling)
        r.close(); r2.close()
    }

    @Test fun pollsWhileStartedAndStopsCompletelyWhenStopped() {
        val r = Rig()
        r.poller.setAutoRefresh(true); r.poller.setForeground(true)
        assertEquals(1, r.reads); assertTrue(r.poller.isPolling)
        r.tick(); assertEquals(2, r.reads)
        r.tick(2); assertEquals(4, r.reads)

        r.poller.setForeground(false) // Activity.onStop: app in background
        assertFalse(r.poller.isPolling)
        r.tick(10)
        assertEquals("not a single repository read while stopped", 4, r.reads)
        r.close()
    }

    @Test fun resumesWithAnImmediateReadWhenStartedAgainAndAutoRefreshIsStillOn() {
        val r = Rig()
        r.poller.setAutoRefresh(true); r.poller.setForeground(true)
        r.poller.setForeground(false); r.tick(5); r.drain()
        val before = r.reads
        r.poller.setForeground(true)
        assertEquals(before + 1, r.reads)
        r.tick(); assertEquals(before + 2, r.reads)
        r.close()
    }

    @Test fun turningAutoRefreshOffStopsEvenInTheForeground() {
        val r = Rig()
        r.poller.setForeground(true); r.poller.setAutoRefresh(true)
        r.poller.setAutoRefresh(false)
        val n = r.reads; r.tick(5)
        assertEquals(n, r.reads); assertFalse(r.poller.isPolling)
        r.poller.setForeground(false); r.poller.setForeground(true)
        assertEquals("a restart does not resurrect a disabled poller", n, r.reads)
        r.close()
    }

    @Test fun repeatedStartDoesNotCreateDuplicateLoops() {
        val r = Rig()
        r.poller.setAutoRefresh(true)
        repeat(4) { r.poller.setForeground(true) }
        assertEquals(1, r.reads)
        r.tick(); assertEquals("one loop, one read per tick", 2, r.reads)
        r.close()
    }

    @Test fun aFailingReadDoesNotEndMonitoring() {
        var fail = true
        val r = Rig(readOnce = { if (fail) throw IllegalStateException("provider") })
        r.poller.setAutoRefresh(true); r.poller.setForeground(true)
        r.tick(); fail = false; r.tick()
        assertEquals(3, r.reads)
        assertTrue(r.poller.isPolling)
        r.close()
    }

    @Test fun cancellingTheOwnerScopeEndsPolling() {
        val r = Rig()
        r.poller.setAutoRefresh(true); r.poller.setForeground(true)
        r.close(); r.tick(5)
        assertEquals(1, r.reads)
        assertFalse(r.poller.isPolling)
    }
}
