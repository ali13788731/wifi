package com.example.netspeed.core.license

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.ProcessLifecycleOwner
import com.farsitel.bazaar.storage.BazaarStorage
import com.farsitel.bazaar.storage.callback.BazaarStorageCallback
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ONE-TIME free trial of the dual-network download: [LIMIT] bytes (500 MB) per Cafe Bazaar account.
 *
 * The used amount lives in Bazaar's per-user CLOUD storage (not only on the phone):
 *  - at every start the app signs in with Bazaar and reads the account's value back, so uninstalling,
 *    clearing data or changing phone never gives a new 500 MB;
 *  - while downloading, every change is written to the cloud (chained writes, failed ones retried, and a
 *    final write with retries when a download stops or the trial ends);
 *  - the larger of (this phone, cloud) always wins; a signed local copy that was edited counts as used up;
 *  - without a verified Bazaar account the trial is not active (fail closed).
 * The counter is clamped, so it never shows more than [LIMIT]. Pro users are never counted.
 * Known limit: a brand-new Bazaar account gets a fresh trial.
 */
@Singleton
class TrialQuota @Inject constructor(@ApplicationContext private val ctx: Context, private val pro: ProState) {

    private val prefs = ctx.getSharedPreferences("trial", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val used = AtomicLong(0L)
    private val lastPushed = AtomicLong(-1L)
    @Volatile private var account = ""
    @Volatile private var verified = false
    @Volatile private var pushing = false
    @Volatile private var pushStartedMs = 0L
    @Volatile private var lastPushMs = 0L
    @Volatile private var lastEmit = 0L
    @Volatile private var dirty = false

    private val _flow = MutableStateFlow(0L)
    /** Bytes of the trial used so far (0..[LIMIT]). Updates at most ~5 times a second. */
    val usedFlow: StateFlow<Long> = _flow.asStateFlow()

    init { load() }

    fun usedBytes(): Long = used.get()
    fun remainingBytes(): Long = (LIMIT - used.get()).coerceAtLeast(0)

    /** True while the trial may still be used: a verified Bazaar account, bytes left, and not Pro. */
    fun active(): Boolean = !pro.isProNow() && verified && used.get() < LIMIT

    /** Counts [n] real downloaded bytes. Never goes above [LIMIT]. */
    fun add(n: Long) {
        if (n <= 0 || !verified) return
        val v = used.updateAndGet { minOf(LIMIT, it + n) }
        dirty = true
        val now = System.currentTimeMillis()
        if (v >= LIMIT || now - lastEmit >= 200) { lastEmit = now; _flow.value = v }
        if (v >= LIMIT) main.post { pushNow() }
    }

    /** Saves on the phone now (about once a second, and on every stop) and writes to the cloud when changed. */
    @Synchronized
    fun flush() {
        _flow.value = used.get()
        if (dirty) {
            dirty = false
            persist()
        }
        pushIfDue()
    }

    // ------------------------------------------------------------ account / cloud

    /**
     * Binds this install to the Bazaar account [id]. [cloudUsed] = what Bazaar's cloud says this account used
     * (0 = nothing saved yet). Returns false when the cloud could not be read (the app then stays closed).
     */
    @Synchronized
    fun bindAccount(id: String, cloudUsed: Long?): Boolean {
        if (id.isEmpty() || cloudUsed == null) return false
        used.set(minOf(maxOf(used.get(), cloudUsed), LIMIT))      // switching account never lowers the amount
        account = id
        verified = true
        lastPushed.set(cloudUsed)
        persist()
        _flow.value = used.get()
        if (needsPush(true)) main.post { pushNow() }
        return true
    }

    /** Parses the record stored in the cloud; a broken or edited record counts as fully used. */
    fun parseCloud(acct: String, text: String): Long {
        val t = text.trim()
        if (t.isEmpty()) return 0L
        val p = t.split("|")
        if (p.size != 3 || p[0] != "v1") return LIMIT
        val u = p[1].toLongOrNull() ?: return LIMIT
        if (u < 0L || p[2] != mac("c|$acct|$u")) return LIMIT
        return minOf(u, LIMIT)
    }

    private fun cloudRecord(): String { val u = used.get(); return "v1|$u|" + mac("c|$account|$u") }

    private fun needsPush(force: Boolean): Boolean {
        if (!verified || account.isEmpty()) return false
        val diff = used.get() - lastPushed.get()
        return if (force) diff > 0L else diff >= 1L
    }

    /** About once a second while downloads run. */
    fun pushIfDue() {
        if (!needsPush(false)) return
        if (System.currentTimeMillis() - lastPushMs < 800L) return
        main.post { push() }
    }

    /** Final write (download stopped, trial finished): retried a few times so it is never lost. */
    fun pushNow() = pushFinal(6)

    private fun pushFinal(left: Int) {
        if (!needsPush(true)) return
        if (pushing && System.currentTimeMillis() - pushStartedMs < 5_000L) {
            if (left > 0) main.postDelayed({ pushFinal(left - 1) }, 1_000L)
            return
        }
        push()
        if (left > 0) main.postDelayed({ pushFinal(left - 1) }, 2_000L)
    }

    private fun push() {
        val now = System.currentTimeMillis()
        if (pushing && now - pushStartedMs < 5_000L) return
        if (!verified || account.isEmpty()) return
        val u = used.get()
        val record = cloudRecord()
        pushing = true; pushStartedMs = now; lastPushMs = now
        try {
            BazaarStorage.saveData(
                context = ctx,
                owner = ProcessLifecycleOwner.get(),
                data = record.toByteArray(Charsets.UTF_8),
                callback = BazaarStorageCallback { r ->
                    pushing = false
                    if (r != null) lastPushed.updateAndGet { maxOf(it, u) }
                    // the number may have moved while this write was running (or it failed): write again
                    if (needsPush(false)) main.postDelayed({ if (needsPush(false)) push() }, if (r != null) 300L else 2_000L)
                }
            )
        } catch (e: Throwable) {
            pushing = false
        }
    }

    // ------------------------------------------------------------ phone copy (signed)

    private fun load() {
        val has = prefs.contains("acct")
        val acct = prefs.getString("acct", "") ?: ""
        val v = prefs.getLong("used", 0L)
        val sig = prefs.getString("sig", "") ?: ""
        val u = if (has && !MessageDigest.isEqual(sig.toByteArray(), localMac(acct, v).toByteArray())) LIMIT else v.coerceIn(0, LIMIT)
        used.set(u)
        _flow.value = u
        // the account is only trusted again after Bazaar confirmed it in this launch (see bindAccount)
    }

    private fun persist() {
        val v = used.get()
        prefs.edit().putString("acct", account).putLong("used", v).putString("sig", localMac(account, v)).apply()
    }

    private fun localMac(acct: String, v: Long) = mac("l|$acct|$v|" + android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID))

    private fun mac(data: String): String {
        val key = MessageDigest.getInstance("SHA-256").digest(("dualnet-trial|" + ctx.packageName + "|k7#Zq!4m").toByteArray())
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** 500 MB, the same "MB" (1024 x 1024) the whole app uses to show sizes. */
        const val LIMIT: Long = 500L * 1024 * 1024
    }
}
