package com.example.netspeed.core.license

import android.content.Context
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
 * Free trial of the dual-network download: [LIMIT] bytes (500 MB) of real downloaded data,
 * counted byte by byte while Wi-Fi AND mobile data work together. When it is used up the free
 * version goes back to one network at a time. Pro users are never counted.
 *
 * The counter is clamped, so it can never show more than [LIMIT]; it is saved about once a
 * second and on every stop, and is signed so an edited value is treated as "used up".
 */
@Singleton
class TrialQuota @Inject constructor(@ApplicationContext private val ctx: Context, private val pro: ProState) {

    private val prefs = ctx.getSharedPreferences("trial", Context.MODE_PRIVATE)
    private val used = AtomicLong(load())
    private val _flow = MutableStateFlow(used.get())
    /** Bytes of the trial used so far (0..[LIMIT]). Updates at most ~5 times a second. */
    val usedFlow: StateFlow<Long> = _flow.asStateFlow()

    @Volatile private var lastEmit = 0L
    @Volatile private var lastSave = 0L
    @Volatile private var dirty = false

    fun usedBytes(): Long = used.get()
    fun remainingBytes(): Long = (LIMIT - used.get()).coerceAtLeast(0)

    /** True while the trial still has bytes left (and the user is not Pro). */
    fun active(): Boolean = !pro.isProNow() && used.get() < LIMIT

    /** Counts [n] real downloaded bytes. Never goes above [LIMIT]. */
    fun add(n: Long) {
        if (n <= 0) return
        val v = used.updateAndGet { minOf(LIMIT, it + n) }
        dirty = true
        val now = System.currentTimeMillis()
        if (v >= LIMIT || now - lastEmit >= 200) { lastEmit = now; _flow.value = v }
        if (v >= LIMIT || now - lastSave >= 1000) flush()
    }

    /** Saves the counter now (also called when a download pauses, ends or fails). */
    @Synchronized
    fun flush() {
        if (!dirty) return
        dirty = false
        lastSave = System.currentTimeMillis()
        val v = used.get()
        _flow.value = v
        prefs.edit().putLong(K_USED, v).putString(K_SIG, sign(v)).apply()
    }

    private fun load(): Long {
        val v = prefs.getLong(K_USED, 0L)
        val sig = prefs.getString(K_SIG, null)
        if (v == 0L && sig == null) return 0L                       // fresh install
        return if (sig != null && MessageDigest.isEqual(sig.toByteArray(), sign(v).toByteArray())) v.coerceIn(0, LIMIT) else LIMIT
    }

    private fun sign(v: Long): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec((ctx.packageName + ":dualnet-trial-v1").toByteArray(), "HmacSHA256"))
        return mac.doFinal(v.toString().toByteArray()).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** 500 MB, the same "MB" (1024 x 1024) the whole app uses to show sizes. */
        const val LIMIT: Long = 500L * 1024 * 1024
        private const val K_USED = "used"
        private const val K_SIG = "sig"
    }
}
