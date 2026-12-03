package com.example.netspeed.core.license

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.netspeed.BuildConfig
import com.example.netspeed.core.notify.PurchaseReminder
import com.example.netspeed.core.trial.Trial
import dagger.hilt.android.qualifiers.ApplicationContext
import ir.cafebazaar.poolakey.Connection
import ir.cafebazaar.poolakey.Payment
import ir.cafebazaar.poolakey.config.PaymentConfiguration
import ir.cafebazaar.poolakey.config.SecurityCheck
import ir.cafebazaar.poolakey.entity.PurchaseState
import ir.cafebazaar.poolakey.request.PurchaseRequest
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides whether this phone's Cafe Bazaar account owns the ONE non-consumable "Pro" product.
 *
 * Design (rewritten after real-world failures):
 *  - ONE instance for the whole app (Hilt singleton). It is not tied to an activity, so changing the language
 *    (activity re-creation) can no longer reset or cancel a check, and Pro can no longer "jump" off and on.
 *  - EVERY check uses a brand-new Poolakey [Payment]. Poolakey disposes its worker thread when it disconnects, so
 *    reusing one Payment for a second check silently never answers: that was the "re-check does nothing" bug.
 *  - A check has a timeout and a few retries; it can never hang and the re-check button is never stuck.
 *  - A failed / unreachable check NEVER removes Pro. Only Bazaar answering "this account does not own it" does, and
 *    in the background that must happen twice in a row (one odd empty answer must not switch Pro off).
 *  - The owned product is also searched without the local signature test as a second step (see [ACCEPT_UNVERIFIED]),
 *    so a wrong / missing RSA key can no longer make a real buyer look like a non-buyer.
 *  - Trying to buy something already owned (Bazaar refuses) ends in a normal re-check, which finds the purchase.
 */
@Singleton
class LicenseManager @Inject constructor(
    @ApplicationContext private val app: Context,
    private val pro: ProState
) {
    enum class State { UNKNOWN, LICENSED, UNLICENSED, NO_BAZAAR, ERROR }

    private sealed class Result {
        object Found : Result()
        object NotFound : Result()
        class Failed(val bazaarMissing: Boolean, val reason: String = "") : Result()
    }

    var state by mutableStateOf(if (pro.isProNow()) State.LICENSED else State.UNKNOWN)
        private set

    /** True only while a check is really running (drives the spinner; the buttons are disabled only then). */
    var checking by mutableStateOf(false)
        private set

    /** Last problem worth showing in the Pro dialog / settings (set only after the user asked for a check or a purchase). */
    var problem by mutableStateOf<State?>(null)
        private set

    /** Time of the last successful Bazaar check (a state, so the settings page updates the moment a check ends). */
    var verifiedAt by mutableLongStateOf(pro.verifiedAt())
        private set

    /** Short technical reason of the last failed check (shown small under the error, helps to find the cause). */
    var detail by mutableStateOf<String?>(null)
        private set

    /** True while the "thank you for buying Pro" animation must be shown. */
    var celebrate by mutableStateOf(false)
        private set

    private val prefs = app.getSharedPreferences("lic_ui", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var pending = false
    private var userInitiated = false
    private var lastReason = ""
    private var lastStartMs = 0L
    private var activityRef: WeakReference<ComponentActivity>? = null

    fun attach(a: ComponentActivity) { activityRef = WeakReference(a) }
    fun detach(a: ComponentActivity) { if (activityRef?.get() === a) activityRef = null }

    // ------------------------------------------------------------------ results

    private fun grant(freshPurchase: Boolean = false) {
        pending = false; checking = false
        prefs.edit().putInt("misses", 0).apply()
        pro.grant(); verifiedAt = pro.verifiedAt()
        state = State.LICENSED; problem = null
        if (freshPurchase) prefs.edit().putBoolean("welcomed", false).apply()
        if (!prefs.getBoolean("welcomed", false)) celebrate = true
        PurchaseReminder.onLicensed(app)                       // bought: stop the reminders
    }

    /** The user closed the thank-you animation. */
    fun celebrated() {
        prefs.edit().putBoolean("welcomed", true).apply()
        celebrate = false
    }

    private fun onNotFound() {
        pending = false; checking = false
        if (pro.isProNow() && !userInitiated) {
            // background check: one empty answer is not enough to take Pro away, it must repeat
            val misses = prefs.getInt("misses", 0) + 1
            prefs.edit().putInt("misses", misses).apply()
            if (misses < 2) return
        }
        prefs.edit().putInt("misses", 0).apply()
        pro.revoke(); state = State.UNLICENSED
        if (userInitiated) problem = State.UNLICENSED
        PurchaseReminder.onUnlicensed(app)
    }

    /** Bazaar could not be asked: Pro that was confirmed recently stays on, nothing is removed. */
    private fun onUnreachable(bazaarMissing: Boolean) {
        pending = false; checking = false
        detail = lastReason.ifEmpty { null }
        val kept = pro.isProNow()
        state = if (kept) State.LICENSED else if (bazaarMissing) State.NO_BAZAAR else State.ERROR
        if (userInitiated) problem = if (bazaarMissing) State.NO_BAZAAR else State.ERROR
    }

    // ------------------------------------------------------------------ checking

    /**
     * Silent at app start ([byUser] = false); shows a message when the user asked. Always ends: every attempt has a
     * timeout, so [checking] always turns false again.
     */
    fun check(byUser: Boolean = false) {
        if (!BuildConfig.LICENSE_REQUIRED) { state = State.LICENSED; return }   // debug build: Pro is always on
        if (pending && !byUser) return
        userInitiated = byUser
        if (byUser) problem = null
        detail = null; lastReason = ""
        val run = ++generation
        pending = true; checking = true
        lastStartMs = System.currentTimeMillis()
        attempt(run, 1, if (byUser) 3 else 2)
    }

    private fun attempt(run: Int, n: Int, max: Int) {
        query(secure = true) { r1 ->
            if (run != generation) return@query
            when (r1) {
                is Result.Found -> grant()
                is Result.NotFound ->
                    if (ACCEPT_UNVERIFIED && BuildConfig.BAZAAR_RSA_KEY.isNotBlank()) {
                        // second look without the local signature test: a signature problem must not hide a real purchase
                        query(secure = false) { r2 ->
                            if (run != generation) return@query
                            if (r2 is Result.Found) grant() else onNotFound()
                        }
                    } else onNotFound()
                is Result.Failed -> {
                    lastReason = r1.reason
                    if (!r1.bazaarMissing && n < max) handler.postDelayed({ if (run == generation) attempt(run, n + 1, max) }, 1200L * n)
                    else if (!r1.bazaarMissing && ACCEPT_UNVERIFIED && BuildConfig.BAZAAR_RSA_KEY.isNotBlank()) {
                        // the signature test itself may be what fails (bad key): last try without it
                        query(secure = false) { r2 ->
                            if (run != generation) return@query
                            if (r2 is Result.Found) grant() else onUnreachable(false)
                        }
                    } else onUnreachable(r1.bazaarMissing)
                }
            }
        }
    }

    /** One complete round trip to Bazaar with a NEW Payment object. [onResult] is called exactly once. */
    private fun query(secure: Boolean, onResult: (Result) -> Unit) {
        val key = BuildConfig.BAZAAR_RSA_KEY
        val cfg = PaymentConfiguration(
            localSecurityCheck = if (secure && key.isNotBlank()) SecurityCheck.Enable(rsaPublicKey = key) else SecurityCheck.Disable
        )
        var done = false
        var conn: Connection? = null
        lateinit var timeout: Runnable
        fun finish(r: Result) {
            if (done) return
            done = true
            handler.removeCallbacks(timeout)
            runCatching { conn?.disconnect() }
            onResult(r)
        }
        timeout = Runnable { finish(Result.Failed(false, "timeout")) }
        handler.postDelayed(timeout, ATTEMPT_TIMEOUT_MS)
        try {
            val pay = Payment(app, cfg)
            conn = pay.connect {
                connectionSucceed {
                    try {
                        pay.getPurchasedProducts {
                            querySucceed { list ->
                                val owned = list.any { it.productId == BuildConfig.BAZAAR_SKU && it.purchaseState != PurchaseState.REFUNDED }
                                if (owned) finish(Result.Found)
                                else try {
                                    // not in the "bought" list: look in the subscriptions list too before saying no
                                    pay.getSubscribedProducts {
                                        querySucceed { subs ->
                                            finish(if (subs.any { it.productId == BuildConfig.BAZAAR_SKU && it.purchaseState != PurchaseState.REFUNDED }) Result.Found else Result.NotFound)
                                        }
                                        queryFailed { finish(Result.NotFound) }
                                    }
                                } catch (t: Throwable) {
                                    finish(Result.NotFound)
                                }
                            }
                            queryFailed { t -> finish(Result.Failed(false, "query: " + (t.message ?: t.javaClass.simpleName))) }
                        }
                    } catch (t: Throwable) {
                        finish(Result.Failed(false, "query: " + (t.message ?: t.javaClass.simpleName)))
                    }
                }
                connectionFailed { finish(Result.Failed(!Trial.isBazaarInstalled(app), "connect")) }
                disconnected { }
            }
        } catch (t: Throwable) {
            finish(Result.Failed(!Trial.isBazaarInstalled(app)))
        }
    }

    /**
     * Called whenever the app comes back to the front and from the gate screen: a check that failed (no internet,
     * Bazaar not signed in yet) is tried again, and a Pro that was not confirmed for a day is refreshed.
     */
    fun recheckIfNeeded() {
        if (!BuildConfig.LICENSE_REQUIRED || pending) return
        val now = System.currentTimeMillis()
        val stale = now - pro.verifiedAt() > REFRESH_MS
        if ((state != State.LICENSED || stale) && now - lastStartMs > MIN_GAP_MS) check()
    }

    // ------------------------------------------------------------------ buying

    fun buy() {
        if (!BuildConfig.LICENSE_REQUIRED) return
        val act = activityRef?.get() ?: return
        userInitiated = true
        problem = null
        val key = BuildConfig.BAZAAR_RSA_KEY
        val cfg = PaymentConfiguration(
            localSecurityCheck = if (key.isNotBlank()) SecurityCheck.Enable(rsaPublicKey = key) else SecurityCheck.Disable
        )
        var conn: Connection? = null
        fun end() { runCatching { conn?.disconnect() } }
        /** Bazaar refused or the user backed out: maybe the product is already owned, so look. */
        fun lookAgain(showFailure: Boolean) {
            end()
            if (showFailure) problem = State.ERROR
            handler.post { check(byUser = false) }
        }
        try {
            val pay = Payment(app, cfg)
            conn = pay.connect {
                connectionSucceed {
                    try {
                        pay.purchaseProduct(act.activityResultRegistry, PurchaseRequest(productId = BuildConfig.BAZAAR_SKU, payload = "")) {
                            purchaseFlowBegan { }
                            failedToBeginFlow { lookAgain(true) }
                            purchaseSucceed { info ->
                                end()
                                if (info.productId == BuildConfig.BAZAAR_SKU) grant(freshPurchase = true) else lookAgain(true)
                            }
                            purchaseCanceled { lookAgain(false) }
                            purchaseFailed { lookAgain(true) }
                        }
                    } catch (t: Throwable) {
                        lookAgain(true)
                    }
                }
                connectionFailed {
                    end()
                    val missing = !Trial.isBazaarInstalled(app)
                    state = if (pro.isProNow()) State.LICENSED else if (missing) State.NO_BAZAAR else State.ERROR
                    problem = if (missing) State.NO_BAZAAR else State.ERROR
                }
                disconnected { }
            }
        } catch (t: Throwable) {
            problem = State.ERROR
        }
    }

    fun clearProblem() { problem = null }

    companion object {
        private const val ATTEMPT_TIMEOUT_MS = 10_000L
        private const val MIN_GAP_MS = 4_000L
        private const val REFRESH_MS = 24L * 3600 * 1000

        /**
         * true = a purchase whose signature does not match [BuildConfig.BAZAAR_RSA_KEY] is still accepted (second look).
         * Set to false for the strictest anti-piracy behaviour, at the price that a wrong RSA key hides real buyers.
         */
        const val ACCEPT_UNVERIFIED = true
    }
}
