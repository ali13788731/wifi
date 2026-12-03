package com.example.netspeed.core.trial

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class QuotaState(
    val used: Long = 0L,
    val limit: Long = Quota.FREE_LIMIT,
    /** The cloud ledger of the signed-in Bazaar account was read in THIS run of the app. */
    val synced: Boolean = false,
    val tampered: Boolean = false,
    val account: String = ""
) {
    val remaining: Long get() = (limit - used).coerceAtLeast(0L)
    val exhausted: Boolean get() = used >= limit
    val fraction: Float get() = (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
}

/**
 * The free 500 MB trial of downloading with Wi-Fi AND mobile data together.
 *
 * ONE-TIME per Bazaar account, it never renews. Anti-abuse design:
 *  - the used amount is mirrored to Bazaar's per-user cloud storage (see [Trial]) after EVERY change, so
 *    uninstalling the app or clearing its data never gives a new 500 MB: at every start the cloud value is
 *    read back and the larger of (local, cloud) wins;
 *  - the app does not open at all until that cloud read worked (no internet = no app, see the gate screen);
 *  - the local copy is signed and device bound: a hand-edited file counts as "fully used";
 *  - if the cloud falls more than [MAX_UNSYNCED] behind (Bazaar blocked), Wi-Fi + mobile stops working.
 * Known limit: a brand-new Bazaar account on a fresh install gets a fresh trial (only a server of your
 * own with phone-number / device attestation can stop that).
 */
object Quota {
    /** 500 MB, counted in 1024-based megabytes - the same unit the app shows everywhere. */
    const val FREE_LIMIT: Long = 500L * 1024L * 1024L
    const val MAX_UNSYNCED: Long = 8L * 1024L * 1024L
    private const val PREFS = "trial_quota"

    private var appCtx: Context? = null
    private val ledger = QuotaLedger(FREE_LIMIT, MAX_UNSYNCED)
    private var account = ""
    private var tampered = false

    private val _state = MutableStateFlow(QuotaState())
    val state: StateFlow<QuotaState> = _state

    @Synchronized
    fun init(ctx: Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        load()
        publish()
    }

    /** Called for every chunk read from the network. Free users only. */
    fun charge(n: Int) {
        ledger.charge(n.toLong())
    }

    /** True while Wi-Fi + mobile data may work together (free trial). */
    fun trialActive(): Boolean = ledger.trialActive()

    /** True once this run of the app has read the cloud ledger. */
    val synced: Boolean get() = ledger.synced

    fun currentUsed(): Long = ledger.used()

    /** Once per second while downloads run: save to disk and refresh the UI. */
    @Synchronized
    fun tick() {
        if (appCtx == null) return
        persist()
        publish()
    }

    /** Cheap UI refresh (no disk write) so the counter is truly live. */
    fun liveRefresh() {
        if (appCtx == null) return
        publish()
    }

    /**
     * Binds this install to the Bazaar account [id]. [cloudUsed] is what Bazaar's cloud says this account
     * already used (0 = nothing saved yet). It must come from a REAL cloud answer: no answer = no binding.
     */
    @Synchronized
    fun bindAccount(id: String, cloudUsed: Long): Boolean {
        if (appCtx == null || id.isEmpty()) return false
        // another account on the same install keeps the local amount too (max rule), so switching accounts never resets it
        ledger.setUsed(maxOf(ledger.used(), cloudUsed))
        ledger.setPushed(cloudUsed)
        account = id
        ledger.synced = true
        persist()
        publish()
        return true
    }

    // ---- cloud mirror (see Trial.kt) ----

    fun cloudRecord(): String = ledger.record(account)
    fun parseCloud(acct: String, text: String): Long = ledger.parse(acct, text)
    fun needsPush(force: Boolean): Boolean = ledger.needsPush(force)
    fun markPushed(v: Long) { ledger.markPushed(v); publish() }
    fun account(): String = account

    // ---- internals ----

    private fun prefs() = appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun macFor(a: String, u: Long): String = Integrity.mac(appCtx!!, "q|$a|$u")

    private fun load() {
        val sp = prefs() ?: return
        val hasData = sp.contains("acct")
        account = sp.getString("acct", "") ?: ""
        val u = sp.getLong("used", 0L)
        val mac = sp.getString("mac", "") ?: ""
        if (hasData && mac != macFor(account, u)) {
            tampered = true                      // edited by hand: fail closed
            ledger.setUsed(FREE_LIMIT)
        } else {
            ledger.setUsed(u)
        }
    }

    private fun persist() {
        val sp = prefs() ?: return
        val u = ledger.used()
        sp.edit().putString("acct", account).putLong("used", u).putString("mac", macFor(account, u)).apply()
    }

    private fun publish() {
        _state.value = QuotaState(ledger.used(), FREE_LIMIT, ledger.synced, tampered, account)
    }
}
