package nl.jarvis.app.logic

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Asks several sources at the same time, so that a slow or broken one never holds up the answer. */
object Race {
    /**
     * The result of the best source: the earlier in [tries] the better. After [soon] milliseconds any good result will do, and after [limit] it is over.
     * Null when nothing came; [why] then tells what went wrong per source.
     */
    fun <T> best(tries: List<Pair<String, () -> List<T>>>, soon: Long, limit: Long, why: MutableList<String> = ArrayList()): Pair<String, List<T>>? {
        if (tries.isEmpty()) return null
        val box = LinkedBlockingQueue<Pair<Int, Result<List<T>>>>(); val start = System.nanoTime(); fun ms() = (System.nanoTime() - start) / 1_000_000
        val done = arrayOfNulls<Result<List<T>>>(tries.size)
        tries.forEachIndexed { i, (n, f) -> Thread({ box.add(i to runCatching(f)) }, "race-$n").apply { isDaemon = true }.start() }
        while (true) {
            // Everything better than this one has already failed: no reason to wait.
            for (i in tries.indices) { val r = done[i] ?: break; val l = r.getOrNull(); if (!l.isNullOrEmpty()) return tries[i].first to l }
            val late = ms() >= soon
            if (late) done.indexOfFirst { !it?.getOrNull().isNullOrEmpty() }.takeIf { it >= 0 }?.let { return tries[it].first to done[it]!!.getOrThrow() }
            if (done.all { it != null } || ms() >= limit) break
            val (i, r) = box.poll(((if (late) limit else soon) - ms()).coerceAtLeast(1), TimeUnit.MILLISECONDS) ?: continue; done[i] = r
        }
        tries.forEachIndexed { i, (n, _) -> why += done[i].let { r -> if (r == null) "$n: te traag" else r.exceptionOrNull()?.let { "$n: ${it.message}" } ?: n } }
        return null
    }
}
