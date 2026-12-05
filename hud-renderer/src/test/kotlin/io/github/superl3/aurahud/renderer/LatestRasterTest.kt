package io.github.superl3.aurahud.renderer

import org.junit.Assert.*
import org.junit.Test

class LatestRasterTest {
    @Test fun burstKeepsOnlyOnePendingAndPublishesCompletedVisibleWork() {
        val queue = LatestRaster<String>()
        val first = queue.offer(1, "first")!!
        for (i in 1..300) assertNull(queue.offer(1, "page$i"))
        val done = queue.complete(first)
        assertTrue(done.publish)
        val latest = done.next!!
        assertEquals("page300", latest.page)
        assertTrue(queue.complete(latest).publish)
        assertFalse(queue.complete(first).publish)
    }
    @Test fun neverEndingUpdatesMakeProgressAtEveryWorkerCompletion() {
        val queue = LatestRaster<Int>()
        var running = queue.offer(1,0)!!
        repeat(50) { round ->
            for (i in 1..5) assertNull(queue.offer(1,round*5+i))
            val done=queue.complete(running)
            assertTrue(done.publish)
            assertEquals(round*5+5,done.next!!.page)
            running=done.next!!
        }
        assertTrue(queue.complete(running).publish)
    }
    @Test fun ownerChangeWithoutExplicitInvalidateIsAlsoFenced() {
        val queue=LatestRaster<String>()
        val first=queue.offer(1,"old")!!
        assertNull(queue.offer(2,"replacement"))
        val completion=queue.complete(first)
        assertFalse(completion.publish)
        assertTrue(queue.complete(completion.next!!).publish)
    }
    @Test fun hideAndReplacementFencePendingAndRunningWork() {
        val queue = LatestRaster<String>()
        val first = queue.offer(1, "private")!!
        assertNull(queue.offer(1, "pending"))
        queue.invalidate()
        assertNull(queue.offer(2, "new owner"))
        val result = queue.complete(first)
        assertFalse(result.publish)
        assertEquals(2L, result.next!!.token)
        queue.invalidate()
        val hidden = queue.complete(result.next!!)
        assertFalse(hidden.publish)
        assertNull(hidden.next)
    }
    @Test fun sameTokenHideAndShowDoesNotPublishPreHideRaster() {
        val queue = LatestRaster<String>()
        val old = queue.offer(1, "old")!!
        queue.invalidate()
        assertNull(queue.offer(1, "new"))
        val done = queue.complete(old)
        assertFalse(done.publish)
        assertTrue(queue.complete(done.next!!).publish)
    }
}
