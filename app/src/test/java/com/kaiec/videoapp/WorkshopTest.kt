package com.kaiec.videoapp

import com.kaiec.videoapp.film.Workshop
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class WorkshopTest {
    private val log = Collections.synchronizedList(ArrayList<String>())
    private val busy = AtomicInteger(); private val most = AtomicInteger()
    private suspend fun work(name: String, ms: Long) {
        most.accumulateAndGet(busy.incrementAndGet(), ::maxOf); log += "$name begins"
        try { delay(ms); log += "$name done" } finally { busy.decrementAndGet() }
    }
    private fun run(block: suspend CoroutineScope.(Workshop) -> Unit) = runBlocking { withTimeout(10_000) { block(Workshop(CoroutineScope(SupervisorJob() + Dispatchers.Default))) }; assertEquals(1, most.get()) }

    @Test fun `the same work is done once`() = run { w ->
        List(5) { launch { w.make("a") { work("a", 100) } } }.joinAll()
        assertEquals(listOf("a begins", "a done"), log)
    }

    @Test fun `work goes on without anybody waiting and can be picked up again`() = run { w ->
        val first = launch { w.make("a") { work("a", 300) } }
        delay(80); first.cancelAndJoin(); delay(50); w.make("a") { work("a", 300) }
        assertEquals(listOf("a begins", "a done"), log)
    }

    @Test fun `outdated work makes room`() = run { w ->
        for (i in 1..4) { val j = launch { w.make("$i") { work("$i", 5000) } }; delay(50); j.cancelAndJoin() }
        w.make("last") { work("last", 20) }
        assertEquals(listOf("1 begins", "2 begins", "3 begins", "4 begins", "last begins", "last done"), log)
    }

    @Test fun `wanted work is finished before the next, unless it is given up`() = run { w ->
        val a = launch { w.make("a") { work("a", 200) } }; delay(50)
        val b = launch { w.make("b") { work("b", 5000) } }; delay(250)
        val c = launch { w.make("c") { work("c", 20) } }; delay(50)
        b.cancel(); joinAll(a, b, c)
        assertEquals(listOf("a begins", "a done", "b begins", "c begins", "c done"), log)
    }

    @Test fun `a failure reaches whoever asked, and the next try starts again`() = run { w ->
        assertTrue(runCatching { w.make("a") { error("full") } }.exceptionOrNull() is IllegalStateException)
        w.make("a") { work("a", 10) }; assertEquals(listOf("a begins", "a done"), log)
    }
}
