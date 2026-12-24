package com.kaiec.videoapp.film

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Slow work, one piece at a time. Whoever asks for the same piece gets the same result. A piece goes on when
 * nobody waits for it any more, as it may soon be wanted again, but it makes room as soon as something else is.
 */
class Workshop(private val scope: CoroutineScope) {
    private class Work(val key: String, val job: Deferred<Unit>) { var waiting = 0; var next = 0 }
    private var now: Work? = null

    suspend fun make(key: String, make: suspend () -> Unit) {
        while (true) {
            val (work, mine) = synchronized(this) {
                val n = now
                if (n == null || n.job.isCompleted) Work(key, scope.async { make() }).also { now = it; it.waiting++ } to true
                else if (n.key == key && !n.job.isCancelled) n.also { it.waiting++ } to true
                else n.also { it.next++; it.makeRoom() } to false
            }
            try { if (mine) return work.job.await() else work.job.join() }
            finally { synchronized(this) { if (mine) { work.waiting--; work.makeRoom() } else work.next-- } }
        }
    }

    private fun Work.makeRoom() { if (waiting == 0 && next > 0) job.cancel() }
}
