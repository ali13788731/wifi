package com.example.netspeed.core.trial

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ProcessLifecycleOwner
import com.farsitel.bazaar.core.BazaarSignIn
import com.farsitel.bazaar.core.callback.BazaarSignInCallback
import com.farsitel.bazaar.core.model.BazaarSignInOptions
import com.farsitel.bazaar.core.model.SignInOption
import com.farsitel.bazaar.storage.BazaarStorage
import com.farsitel.bazaar.storage.callback.BazaarStorageCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class TrialStatus { Checking, NeedLogin, NeedBazaar, Ready }

data class TrialState(
    val status: TrialStatus = TrialStatus.NeedLogin,
    val error: Boolean = false,
    /** True when the check could not start because the phone has no internet. */
    val offline: Boolean = false
)

/**
 * Forced Bazaar sign-in + the trial ledger kept in Bazaar's per-user cloud storage.
 *  - at EVERY start of the app (not only the first one) the app asks Bazaar who is signed in and reads that
 *    account's saved usage; until that worked the app shows the gate screen and nothing else;
 *  - no internet / no answer from Bazaar = still locked (never "assume zero");
 *  - while downloading, EVERY change of the used amount is pushed to the cloud right away (writes are
 *    chained: as soon as one is confirmed the next one starts if the number moved again, failed writes
 *    are retried), and the final value is written with retries when a download stops.
 */
object Trial {
    private const val BAZAAR = "com.farsitel.bazaar"
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(TrialState())
    val state: StateFlow<TrialState> = _state
    val isReady: Boolean get() = _state.value.status == TrialStatus.Ready

    @Volatile private var pushing = false
    @Volatile private var pushStartedMs = 0L
    @Volatile private var lastPushMs = 0L

    /** Call once in Application.onCreate(): a new process is never "ready" before the cloud was read. */
    fun init(ctx: Context) {
        _state.value = if (!isBazaarInstalled(ctx)) TrialState(TrialStatus.NeedBazaar) else TrialState(TrialStatus.NeedLogin)
    }

    fun isBazaarInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(BAZAAR, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    } catch (e: Throwable) {
        true
    }

    /** Asks Bazaar who is signed in and syncs the cloud ledger. Safe to call repeatedly. */
    fun refresh(a: ComponentActivity) {
        val ctx = a.applicationContext
        if (isReady) return
        if (!isBazaarInstalled(ctx)) { set(TrialStatus.NeedBazaar); return }
        if (!hasInternet(ctx)) { set(TrialStatus.NeedLogin, error = true, offline = true); return }
        set(TrialStatus.Checking)
        // never hang on "checking": no answer within 20 s = stay locked and let the user retry
        main.postDelayed({
            if (!isReady && _state.value.status == TrialStatus.Checking) {
                set(TrialStatus.NeedLogin, error = true, offline = !hasInternet(ctx))
            }
        }, 20_000L)
        try {
            BazaarSignIn.getLastSignedInAccount(a, a, BazaarSignInCallback { resp ->
                val id = resp?.data?.accountId
                main.post { onAccount(a, id) }
            })
        } catch (e: Throwable) {
            main.post { if (!isReady) set(TrialStatus.NeedLogin, error = true) }
        }
    }

    private fun onAccount(a: ComponentActivity, id: String?) {
        if (isReady) return
        if (id.isNullOrEmpty()) {
            set(TrialStatus.NeedLogin)          // not signed in (or permission not granted): must log in
            return
        }
        try {
            BazaarStorage.getSavedData(
                context = a,
                owner = a,
                callback = BazaarStorageCallback { r ->
                    val cloud: Long? = if (r == null) {
                        null
                    } else {
                        val t = r.data?.let { String(it, Charsets.UTF_8) }.orEmpty().trim()
                        if (t.isEmpty()) 0L else Quota.parseCloud(id, t)
                    }
                    main.post { bind(a.applicationContext, id, cloud) }
                }
            )
        } catch (e: Throwable) {
            main.post { bind(a.applicationContext, id, null) }
        }
    }

    private fun bind(ctx: Context, id: String, cloud: Long?) {
        if (cloud != null && Quota.bindAccount(id, cloud)) {
            set(TrialStatus.Ready)
            if (Quota.needsPush(true)) push(ctx)
        } else {
            set(TrialStatus.NeedLogin, error = true)     // could not read the cloud: stay locked and let the user retry
        }
    }

    /** From the download engine (about once per second while downloading). */
    fun pushIfDue(ctx: Context) {
        if (!Quota.needsPush(false)) return
        if (System.currentTimeMillis() - lastPushMs < 800L) return
        push(ctx)
    }

    /** Immediate write (a download stopped or finished). */
    fun pushNow(ctx: Context) {
        pushFinal(ctx, 6)
    }

    /** The last write must not be lost because an earlier one was still in flight: retry a few times. */
    private fun pushFinal(ctx: Context, left: Int) {
        if (!Quota.needsPush(true)) return
        if (pushing && System.currentTimeMillis() - pushStartedMs < 5_000L) {
            if (left > 0) main.postDelayed({ pushFinal(ctx, left - 1) }, 1_000L)
            return
        }
        push(ctx)
        if (left > 0) main.postDelayed({ pushFinal(ctx, left - 1) }, 2_000L)
    }

    private fun push(ctx: Context) {
        val now = System.currentTimeMillis()
        if (pushing && now - pushStartedMs < 5_000L) return
        if (!Quota.synced || Quota.account().isEmpty()) return
        val used = Quota.currentUsed()
        val record = Quota.cloudRecord()
        pushing = true
        pushStartedMs = now
        lastPushMs = now
        val app = ctx.applicationContext
        main.post {
            try {
                BazaarStorage.saveData(
                    context = app,
                    owner = ProcessLifecycleOwner.get(),
                    data = record.toByteArray(Charsets.UTF_8),
                    callback = BazaarStorageCallback { r ->
                        pushing = false
                        if (r != null) Quota.markPushed(used)
                        // chain: the number may have moved while this write was in flight (or the write failed)
                        if (Quota.needsPush(false)) {
                            main.postDelayed({ if (Quota.needsPush(false)) push(app) }, if (r != null) 300L else 2_000L)
                        }
                    }
                )
            } catch (e: Throwable) {
                pushing = false
            }
        }
    }

    private fun set(s: TrialStatus, error: Boolean = false, offline: Boolean = false) {
        _state.value = TrialState(s, error, offline)
    }

    /**
     * True when ANY network (Wi-Fi, mobile, ...) can carry internet. Deliberately NOT "validated": Android's own
     * connectivity check often fails in some countries and on some Wi-Fi networks although the connection works,
     * and while Wi-Fi and mobile data come up together the "active" network can briefly be the wrong one.
     * Whether Bazaar is really reachable is decided by the Bazaar call itself.
     */
    @Suppress("DEPRECATION")
    fun hasInternet(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
    } catch (e: Throwable) {
        true // cannot tell: let the real Bazaar call decide
    }

    // ---- sign-in helper for the gate screen ----

    fun signInIntent(ctx: Context) = try {
        BazaarSignIn.getClient(
            ctx,
            BazaarSignInOptions.Builder(SignInOption.DEFAULT_SIGN_IN).build()
        ).getSignInIntent()
    } catch (e: Throwable) {
        null
    }
}
