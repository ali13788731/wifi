package com.example.netspeed.core.license

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.netspeed.BuildConfig
import com.example.netspeed.core.notify.PurchaseReminder
import ir.cafebazaar.poolakey.Connection
import ir.cafebazaar.poolakey.Payment
import ir.cafebazaar.poolakey.config.PaymentConfiguration
import ir.cafebazaar.poolakey.config.SecurityCheck
import ir.cafebazaar.poolakey.request.PurchaseRequest

/**
 * Talks to Cafe Bazaar (Poolakey) about the ONE non-consumable "Pro" product ([BuildConfig.BAZAAR_SKU]).
 *
 * The app is FREE and never blocked. This class only decides whether [ProState] is granted:
 * ownership is checked against the Bazaar account signed in on THIS phone, so an APK copied from
 * someone else is simply the free version. The result of [ProState] is what the rest of the app reads.
 */
class LicenseManager(private val activity: ComponentActivity, private val pro: ProState) {

    enum class State { CHECKING, LICENSED, UNLICENSED, NO_BAZAAR, ERROR }

    var state by mutableStateOf(if (pro.isProNow()) State.LICENSED else State.CHECKING)
        private set

    /** Last problem worth showing in the Pro dialog (only set after the user pressed buy / re-check). */
    var problem by mutableStateOf<State?>(null)
        private set

    /** Time of the last successful Bazaar check; a state the UI can read so it refreshes the moment a check ends. */
    var verifiedAt by mutableLongStateOf(pro.verifiedAt())
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var pending = false          // a check is in flight and has not answered yet
    private var generation = 0
    private var lastStartMs = 0L

    private var userInitiated = false
    private var connection: Connection? = null
    private val payment: Payment? by lazy {
        if (!BuildConfig.LICENSE_REQUIRED) null
        else Payment(activity, PaymentConfiguration(localSecurityCheck = SecurityCheck.Enable(rsaPublicKey = BuildConfig.BAZAAR_RSA_KEY)))
    }

    private fun grant() {
        pending = false
        pro.grant(); verifiedAt = pro.verifiedAt(); state = State.LICENSED; problem = null
        PurchaseReminder.onLicensed(activity.applicationContext)      // bought: stop the reminders
    }

    private fun revoke() {
        pending = false
        pro.revoke(); state = State.UNLICENSED
        if (userInitiated) problem = State.UNLICENSED
        PurchaseReminder.onUnlicensed(activity.applicationContext)    // Bazaar confirmed: not bought -> remind later
    }

    /** Bazaar could not be reached: a recent successful check keeps Pro on, otherwise stay free. */
    private fun unreachable(noBazaar: Boolean) {
        pending = false
        val kept = pro.isProNow()
        state = if (kept) State.LICENSED else if (noBazaar) State.NO_BAZAAR else State.ERROR
        if (!kept && userInitiated) problem = state
    }

    /** Silent at app start ([byUser] = false); shows a message in the Pro dialog when the user asked. */
    fun check(byUser: Boolean = false) {
        val p = payment ?: return
        userInitiated = byUser
        if (byUser) problem = null
        if (state != State.LICENSED) state = State.CHECKING
        pending = true
        lastStartMs = System.currentTimeMillis()
        val gen = ++generation
        // Bazaar sometimes never answers (no internet, service asleep): do not stay on "checking" forever.
        handler.postDelayed({ if (pending && gen == generation) unreachable(false) }, CHECK_TIMEOUT_MS)
        connection?.disconnect()
        connection = p.connect {
            connectionSucceed {
                p.getPurchasedProducts {
                    querySucceed { list -> if (list.any { it.productId == BuildConfig.BAZAAR_SKU }) grant() else revoke() }
                    queryFailed { unreachable(false) }
                }
            }
            connectionFailed { unreachable(true) }
            disconnected { }
        }
    }

    /**
     * Called when the app comes back to the front and from the gate screen: a check that failed (no internet,
     * Bazaar not signed in yet) is simply tried again, and a Pro that was not verified for a day is refreshed.
     */
    fun recheckIfNeeded() {
        if (payment == null || pending) return
        val now = System.currentTimeMillis()
        val stale = now - pro.verifiedAt() > REFRESH_MS
        if ((state != State.LICENSED || stale) && now - lastStartMs > MIN_GAP_MS) check()
    }

    fun buy() {
        val p = payment ?: return
        userInitiated = true
        problem = null
        p.purchaseProduct(activity.activityResultRegistry, PurchaseRequest(productId = BuildConfig.BAZAAR_SKU, payload = "")) {
            purchaseFlowBegan { }
            failedToBeginFlow { state = State.NO_BAZAAR; problem = State.NO_BAZAAR }
            purchaseSucceed { grant() }
            purchaseCanceled { }
            purchaseFailed { state = State.ERROR; problem = State.ERROR }
        }
    }

    companion object {
        private const val CHECK_TIMEOUT_MS = 15_000L
        private const val MIN_GAP_MS = 4_000L
        private const val REFRESH_MS = 24L * 3600 * 1000
    }

    fun clearProblem() { problem = null }

    fun release() { connection?.disconnect(); connection = null }
}
