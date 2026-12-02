package com.example.netspeed.core.license

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.netspeed.BuildConfig
import com.example.netspeed.core.notify.PurchaseReminder
import com.farsitel.bazaar.core.BazaarSignIn
import com.farsitel.bazaar.core.callback.BazaarSignInCallback
import com.farsitel.bazaar.core.model.BazaarSignInOptions
import com.farsitel.bazaar.core.model.SignInOption
import com.farsitel.bazaar.storage.BazaarStorage
import com.farsitel.bazaar.storage.callback.BazaarStorageCallback
import ir.cafebazaar.poolakey.Connection
import ir.cafebazaar.poolakey.Payment
import ir.cafebazaar.poolakey.config.PaymentConfiguration
import ir.cafebazaar.poolakey.config.SecurityCheck
import ir.cafebazaar.poolakey.request.PurchaseRequest

/**
 * Talks to Cafe Bazaar (Poolakey) about the ONE non-consumable "Pro" product ([BuildConfig.BAZAAR_SKU]).
 *
 * Every launch MUST reach Cafe Bazaar: [gate] stays != [Gate.OK] (the app shows a blocking screen)
 * until there is a working internet connection, Bazaar answered the purchase query and (free users)
 * the Bazaar account is signed in and its trial usage was read from Bazaar's cloud storage. Without
 * internet, or without Bazaar, the app does not work. Debug builds skip the gate.
 *
 * The result decides [ProState]: Pro bought = unlimited dual network, otherwise the free version
 * with its 500 MB dual-network trial ([TrialQuota]).
 */
class LicenseManager(
    private val activity: ComponentActivity, private val pro: ProState, private val quota: TrialQuota
) {

    enum class State { CHECKING, LICENSED, UNLICENSED, NO_BAZAAR, ERROR }

    /** What the start-up screen shows. OK = the app may open. */
    enum class Gate { CHECKING, OK, NO_INTERNET, NO_BAZAAR, NEED_LOGIN, ERROR }

    var state by mutableStateOf(if (pro.isProNow()) State.LICENSED else State.CHECKING)
        private set

    var gate by mutableStateOf(if (BuildConfig.LICENSE_REQUIRED) Gate.CHECKING else Gate.OK)
        private set

    /** Last problem worth showing in the Pro dialog (only set after the user pressed buy / re-check). */
    var problem by mutableStateOf<State?>(null)
        private set

    private var userInitiated = false
    private var connection: Connection? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { fail(Gate.ERROR) }
    private val payment: Payment? by lazy {
        if (!BuildConfig.LICENSE_REQUIRED) null
        else Payment(activity, PaymentConfiguration(localSecurityCheck = SecurityCheck.Enable(rsaPublicKey = BuildConfig.BAZAAR_RSA_KEY)))
    }

    /** True when at least one network really has internet (validated by Android, not just connected). */
    fun hasInternet(): Boolean {
        val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.allNetworks.any {
            cm.getNetworkCapabilities(it)?.let { c ->
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
        }
    }

    private fun grant() {
        handler.removeCallbacks(timeout)
        pro.grant(); state = State.LICENSED; problem = null; gate = Gate.OK
        PurchaseReminder.onLicensed(activity.applicationContext)      // bought: stop the reminders
    }

    private fun revoke() {
        handler.removeCallbacks(timeout)
        pro.revoke(); state = State.UNLICENSED
        if (userInitiated) problem = State.UNLICENSED
        PurchaseReminder.onUnlicensed(activity.applicationContext)    // Bazaar confirmed: not bought -> trial / free
        syncTrial()                                                   // free users must sign in: the 500 MB lives in Bazaar's cloud
    }

    /** Intent of Bazaar's sign-in screen (null if this Bazaar version cannot do it). */
    fun signInIntent(): android.content.Intent? = try {
        BazaarSignIn.getClient(activity, BazaarSignInOptions.Builder(SignInOption.DEFAULT_SIGN_IN).build()).getSignInIntent()
    } catch (e: Throwable) { null }

    /** Who is signed in to Bazaar, then read this account's trial usage from Bazaar's cloud. Any failure keeps the app closed. */
    private fun syncTrial() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 20_000)
        try {
            BazaarSignIn.getLastSignedInAccount(activity, activity, BazaarSignInCallback { resp ->
                val id = resp?.data?.accountId
                handler.post {
                    if (id.isNullOrEmpty()) { handler.removeCallbacks(timeout); gate = Gate.NEED_LOGIN; return@post }
                    readCloud(id)
                }
            })
        } catch (e: Throwable) { handler.post { fail(Gate.ERROR) } }
    }

    private fun readCloud(id: String) {
        try {
            BazaarStorage.getSavedData(context = activity, owner = activity, callback = BazaarStorageCallback { r ->
                val cloud: Long? = if (r == null) null else
                    quota.parseCloud(id, r.data?.let { String(it, Charsets.UTF_8) }.orEmpty())
                handler.post {
                    handler.removeCallbacks(timeout)
                    if (quota.bindAccount(id, cloud)) gate = Gate.OK else fail(Gate.ERROR)
                }
            })
        } catch (e: Throwable) { handler.post { fail(Gate.ERROR) } }
    }

    /** Bazaar / internet unreachable: the app stays closed (no offline grace any more). */
    private fun fail(g: Gate) {
        handler.removeCallbacks(timeout)
        connection?.disconnect(); connection = null
        gate = g
        state = if (g == Gate.NO_BAZAAR) State.NO_BAZAAR else State.ERROR
        if (userInitiated) problem = state
    }

    /** At app start and on every "try again". [byUser] = true also shows a message in the Pro dialog. */
    fun check(byUser: Boolean = false) {
        val p = payment ?: run { gate = Gate.OK; return }
        userInitiated = byUser
        if (byUser) problem = null
        handler.removeCallbacks(timeout)
        connection?.disconnect(); connection = null
        if (!hasInternet()) { fail(Gate.NO_INTERNET); return }
        if (gate != Gate.OK) gate = Gate.CHECKING
        if (state != State.LICENSED) state = State.CHECKING
        handler.postDelayed(timeout, 20_000)
        connection = p.connect {
            connectionSucceed {
                p.getPurchasedProducts {
                    querySucceed { list -> if (list.any { it.productId == BuildConfig.BAZAAR_SKU }) grant() else revoke() }
                    queryFailed { fail(Gate.ERROR) }
                }
            }
            connectionFailed { fail(Gate.NO_BAZAAR) }
            disconnected { }
        }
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

    fun clearProblem() { problem = null }

    fun release() { handler.removeCallbacks(timeout); connection?.disconnect(); connection = null }
}
