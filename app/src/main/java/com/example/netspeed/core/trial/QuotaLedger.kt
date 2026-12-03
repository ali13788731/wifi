package com.example.netspeed.core.trial

import java.util.concurrent.atomic.AtomicLong

/**
 * The pure counting rules of the free dual-network trial (no Android classes, so it is unit-tested).
 *
 *  - [used] never goes above [limit]: the stored number is EXACTLY the limit when the trial is over;
 *  - [pushed] is the value Bazaar's cloud has confirmed;
 *  - the trial only works while this process has read the cloud ([synced]) and the cloud is not
 *    more than [maxUnsynced] bytes behind (so blocking Bazaar's network cannot give extra data).
 */
class QuotaLedger(val limit: Long, private val maxUnsynced: Long) {
    private val used = AtomicLong(0L)
    private val pushed = AtomicLong(-1L)

    @Volatile
    var synced: Boolean = false

    fun used(): Long = used.get()
    fun pushed(): Long = pushed.get()
    fun setUsed(v: Long) { used.set(v.coerceIn(0L, limit)) }
    fun setPushed(v: Long) { pushed.set(v) }

    /** Adds [n] bytes, clamped to the limit. Returns how many bytes really fitted. */
    fun charge(n: Long): Long {
        if (n <= 0L) return 0L
        while (true) {
            val cur = used.get()
            if (cur >= limit) return 0L
            val take = minOf(n, limit - cur)
            if (used.compareAndSet(cur, cur + take)) return take
        }
    }

    val exhausted: Boolean get() = used.get() >= limit

    /** True while Wi-Fi + mobile data may work together for a free user. */
    fun trialActive(): Boolean {
        if (!synced) return false
        val u = used.get()
        if (u >= limit) return false
        return u - pushed.get().coerceAtLeast(0L) < maxUnsynced
    }

    fun needsPush(force: Boolean): Boolean {
        if (!synced) return false
        val diff = used.get() - pushed.get()
        return if (force) diff > 0L else diff >= 1L
    }

    fun markPushed(v: Long) {
        while (true) {
            val cur = pushed.get()
            if (v <= cur || pushed.compareAndSet(cur, v)) return
        }
    }

    /** Record written to Bazaar storage: "v1|used|signature". */
    fun record(account: String): String {
        val u = used.get()
        return "v1|$u|" + Integrity.macPlain("c|$account|$u")
    }

    /** Used bytes from a cloud record of [account]; a broken or edited record counts as fully used. */
    fun parse(account: String, text: String): Long {
        val p = text.trim().split("|")
        if (p.size != 3 || p[0] != "v1") return limit
        val u = p[1].toLongOrNull() ?: return limit
        if (u < 0L || p[2] != Integrity.macPlain("c|$account|$u")) return limit
        return minOf(u, limit)
    }
}
