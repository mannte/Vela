package app.vela.ui.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Route
import app.vela.core.nav.LaneProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LaneProfileReadsTest {
    private val scope = CoroutineScope(Dispatchers.Default)

    private fun route(end: Double) =
        Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, end)), emptyList(), 1000.0, 60.0, null)

    private fun LaneProfileReads.await(r: Route) = runBlocking {
        withTimeout(5_000) { profile.first { it?.first === r } }!!.second
    }

    @Test fun `a replaced read that finishes last does not win`() {
        val reads = LaneProfileReads()
        val old = LaneProfile(emptyList())
        val new = LaneProfile(emptyList())
        val started = CountDownLatch(1)
        val hold = CountDownLatch(1)
        val oldDone = CountDownLatch(1)
        val a = route(0.01)
        val b = route(0.02)
        reads.ensure(a, scope) { started.countDown(); hold.await(5, TimeUnit.SECONDS); oldDone.countDown(); old }
        started.await(5, TimeUnit.SECONDS)
        reads.ensure(b, scope) { new }
        assertSame(new, reads.await(b))
        hold.countDown()
        oldDone.await(5, TimeUnit.SECONDS)
        Thread.sleep(100)
        assertSame(b, reads.profile.value!!.first)
        assertSame(new, reads.profile.value!!.second)
    }

    @Test fun `a new route object on the same line is not read again`() {
        val reads = LaneProfileReads()
        val p = LaneProfile(emptyList())
        val count = AtomicInteger()
        val hold = CountDownLatch(1)
        val a = route(0.01)
        reads.ensure(a, scope) { count.incrementAndGet(); hold.await(5, TimeUnit.SECONDS); p }
        val during = a.copy(durationSeconds = 70.0)
        reads.ensure(during, scope) { count.incrementAndGet(); null }
        hold.countDown()
        assertSame(p, reads.await(during))
        val after = a.copy(durationSeconds = 80.0)
        reads.ensure(after, scope) { count.incrementAndGet(); null }
        assertSame(p, reads.await(after))
        assertEquals(1, count.get())
    }

    @Test fun `no route drops the profile, and the line is read afresh after`() {
        val reads = LaneProfileReads()
        val p = LaneProfile(emptyList())
        val a = route(0.01)
        reads.ensure(a, scope) { null }
        assertNull(reads.await(a))
        reads.ensure(null, scope) { null }
        assertNull(reads.profile.value)
        reads.ensure(a, scope) { p }
        assertSame(p, reads.await(a))
    }
}
