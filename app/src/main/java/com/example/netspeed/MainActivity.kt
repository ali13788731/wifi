package com.example.netspeed

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import androidx.lifecycle.lifecycleScope
import com.example.netspeed.core.common.LinkDetector
import com.example.netspeed.core.license.LicenseManager
import com.example.netspeed.core.notify.Notify
import com.example.netspeed.core.notify.UpdateChecker
import com.example.netspeed.core.trial.Trial
import com.example.netspeed.core.trial.TrialStatus
import com.example.netspeed.core.ui.TrialGateScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.example.netspeed.core.ui.AppViewModel
import com.example.netspeed.core.ui.Brand
import com.example.netspeed.core.ui.DualNetTheme
import com.example.netspeed.core.ui.LocalLicense
import com.example.netspeed.core.ui.ProDialog
import com.example.netspeed.core.ui.ProLockedScreen
import com.example.netspeed.core.ui.ProWelcome
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import com.example.netspeed.core.ui.Splash
import com.example.netspeed.feature.diagnostics.DiagnosticsScreen
import com.example.netspeed.feature.downloads.AddDownloadSheet
import com.example.netspeed.feature.downloads.DownloadsScreen
import com.example.netspeed.feature.history.HistoryScreen
import com.example.netspeed.feature.history.StatsScreen
import com.example.netspeed.feature.home.HomeScreen
import com.example.netspeed.feature.settings.SettingsScreen
import com.example.netspeed.service.DownloadService
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale

/** A link waiting to be shown in the "new download" sheet. [auto] = check it immediately. */
private data class Incoming(val url: String, val auto: Boolean)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()
    private val license: LicenseManager get() = vm.license
    private var incoming by mutableStateOf<Incoming?>(null)
    private var uiLang = "system"

    override fun attachBaseContext(base: Context) = super.attachBaseContext(wrapLocale(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A fresh start (savedInstanceState == null) means the app was closed and opened again.
        // Minimising and coming back never calls onCreate, and a recreate (language change) has a
        // saved state, so the splash is NOT shown for those.
        splashShowing = savedInstanceState == null
        license.attach(this)
        lifecycleScope.launch {
            // internet came back (or just arrived at the very first start): ask Bazaar again about the purchase
            vm.net.map { it.wifi.usable || it.mobile.usable }.distinctUntilChanged().collect { up -> if (up) license.recheckIfNeeded() }
        }
        // a fresh start asks Bazaar; a re-creation (language change) keeps the answer the singleton already has
        if (savedInstanceState == null) license.check() else license.recheckIfNeeded()
        uiLang = getSharedPreferences("ui", MODE_PRIVATE).getString("lang", "system") ?: "system"
        // First thing at EVERY start: ask Cafe Bazaar who is signed in and read that account's saved usage
        // of the 500 MB trial. Until this works the gate screen is shown (see setContent below).
        if (!Trial.isReady) Trial.refresh(this)
        UpdateChecker.checkNow(this)
        handleIntent(intent)
        setContent {
            val settings by vm.settings.collectAsState()
            val systemDir = LocalLayoutDirection.current
            // Persian = right-to-left everywhere, including the menu. The language comes from the SAME place the
            // resources are wrapped from (uiLang), never from the asynchronous settings store: two sources made
            // the direction / texts disagree for a moment after a language change.
            val dir = when (uiLang) {
                "fa" -> LayoutDirection.Rtl
                "en" -> LayoutDirection.Ltr
                else -> systemDir
            }
            CompositionLocalProvider(LocalLayoutDirection provides dir, LocalLicense provides license) {
                DualNetTheme(settings.theme) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        var splash by rememberSaveable { mutableStateOf(splashShowing) }
                        val trial by Trial.state.collectAsState()
                        val pro by vm.isPro.collectAsState()
                        // Free users must be connected to Bazaar (internet needed) so the exact trial usage is known.
                        // Pro owners (checked with Bazaar within the last 30 days) and debug builds skip the gate.
                        val gate = BuildConfig.LICENSE_REQUIRED && !pro && trial.status != TrialStatus.Ready
                        if (splash) Splash {
                            splashShowing = false; splash = false
                            checkClipboard()          // focus event came while the splash was on: look now
                        } else if (gate) TrialGateScreen() else AppRoot()
                        if (!splash && !gate && license.celebrate) ProWelcome { license.celebrated() }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.netForeground(true)      // keep Wi-Fi AND mobile visible while the app is on screen
    }

    override fun onStop() {
        vm.netForeground(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        vm.netForeground(true)      // re-read the networks: they may have changed while we were away
        license.recheckIfNeeded()   // a failed / old purchase check is repeated (e.g. internet came back)
        if (!Trial.isReady && Trial.state.value.status != TrialStatus.Checking) Trial.refresh(this)
    }

    override fun onDestroy() { license.detach(this); super.onDestroy() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** A link opened/shared from another app is checked at once, but only started after the user confirms. */
    private fun handleIntent(i: Intent?) {
        val url = when (i?.action) {
            Intent.ACTION_SEND -> LinkDetector.extract(i.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> i.dataString?.trim()
            else -> null
        }
        if (url != null && url.startsWith("http", true)) incoming = Incoming(url, true)
    }

    /**
     * Android only lets the focused app read the clipboard, so this runs when the app comes to the
     * front (and once more when the splash ends). A copied link opens the new-download window only
     * if it really is a downloadable FILE; ordinary web-page links are ignored.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) checkClipboard()
    }

    private fun checkClipboard() {
        if (splashShowing || !vm.settings.value.clipboardDetect) return
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val link = runCatching {
            LinkDetector.extract(cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString())
        }.getOrNull() ?: return
        // Same link + same copy time = already handled. Copying it again gives a new timestamp.
        val stamp = runCatching { cm.primaryClipDescription?.timestamp ?: 0L }.getOrDefault(0L)
        val key = "$link|$stamp"
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getString("lastClip", null) == key) return
        prefs.edit().putString("lastClip", key).apply()
        lifecycleScope.launch {
            if (vm.isDownloadable(link)) incoming = Incoming(link, true)
        }
    }

    private fun startSpeedService() {
        val ok = Build.VERSION.SDK_INT < 33 ||
            PermissionChecker.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PermissionChecker.PERMISSION_GRANTED
        // The notification exists only while a download runs: DownloadManager starts the service then.
        if (!ok) return
    }

    @Composable
    private fun AppRoot() {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var showAdd by rememberSaveable { mutableStateOf(false) }
        var showDiag by rememberSaveable { mutableStateOf(false) }
        var prefill by remember { mutableStateOf<Incoming?>(null) }
        val isPro by vm.isPro.collectAsState()
        var proDialog by remember { mutableStateOf<Int?>(null) }

        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { startSpeedService() }
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else startSpeedService()
            vm.manager.restore()
        }
        LaunchedEffect(incoming) {
            incoming?.let { prefill = it; showAdd = true; incoming = null }
        }
        BackHandler(showDiag) { showDiag = false }
        // another screen asked to open a settings page (e.g. "download with one network")
        LaunchedEffect(vm.settingsRequest) {
            if (vm.settingsRequest != null) { tab = 4; showDiag = false; showAdd = false }
        }
        // room for the floating bar INCLUDING the system navigation bar, so the last row is never hidden under it
        val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

        val open: (String) -> Unit = { p -> runCatching { startActivity(vm.storage.openIntent(p)) } }
        val share: (String) -> Unit = { p -> runCatching { startActivity(vm.storage.shareIntent(p)) } }

        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.fillMaxSize().padding(bottom = 96.dp + navInset)) {
                AnimatedContent(
                    targetState = if (showDiag) -1 else tab,
                    // only a very short cross-fade when the user switches tab; no sliding
                    transitionSpec = { fadeIn(tween(120)) togetherWith fadeOut(tween(80)) },
                    label = "page"
                ) { page ->
                    when (page) {
                        -1 -> Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(4.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton({ showDiag = false }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                            }
                            DiagnosticsScreen(vm)
                        }
                        0 -> HomeScreen(vm, open, share) { showDiag = true }
                        1 -> DownloadsScreen(vm, open, share)
                        2 -> if (isPro) HistoryScreen(vm, open, share) else ProLockedScreen(R.string.pro_history_locked) { proDialog = R.string.pro_feat_history }
                        3 -> if (isPro) StatsScreen(vm) else ProLockedScreen(R.string.pro_stats_locked) { proDialog = R.string.pro_feat_stats }
                        else -> SettingsScreen(vm) { lang ->
                            getSharedPreferences("ui", MODE_PRIVATE).edit().putString("lang", lang).apply()
                            recreate()
                        }
                    }
                }
            }
            // "New download" button: right above the floating bar, never on top of it
            if (tab == 0 && !showDiag) ExtendedFloatingActionButton(
                onClick = { prefill = null; showAdd = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = navInset + 88.dp),
                shape = RoundedCornerShape(28.dp),
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text(stringResource(R.string.add_download), fontWeight = FontWeight.Bold, maxLines = 1) }
            )
            NavPill(
                tab, { tab = it; showDiag = false },
                listOf(
                    Icons.Rounded.Home to R.string.nav_home, Icons.Rounded.Download to R.string.nav_downloads,
                    Icons.Rounded.History to R.string.nav_history, Icons.Rounded.BarChart to R.string.nav_stats,
                    Icons.Rounded.Settings to R.string.nav_settings
                ),
                Modifier.align(Alignment.BottomCenter)
            )
        }
        if (showAdd) AddDownloadSheet(vm, prefill?.url, prefill?.auto == true) { showAdd = false }
        if (proDialog != null && !isPro) ProDialog(proDialog) { proDialog = null }
    }

    companion object {
        /** True only from a fresh launch until the splash finishes. Never stays true across restarts. */
        @Volatile private var splashShowing = false

        /** Applies the in-app language choice (fa/en/system) before any resource is read. */
        fun wrapLocale(base: Context): Context {
            val lang = base.getSharedPreferences("ui", MODE_PRIVATE).getString("lang", "system") ?: "system"
            if (lang == "system") {
                com.example.netspeed.core.common.Format.persian = Locale.getDefault().language == "fa"
                return base
            }
            com.example.netspeed.core.common.Format.persian = lang == "fa"
            val cfg = Configuration(base.resources.configuration)
            val loc = Locale(lang)
            Locale.setDefault(loc)
            cfg.setLocale(loc)
            cfg.setLayoutDirection(loc)
            return base.createConfigurationContext(cfg)
        }
    }
}

/** Floating rounded navigation bar: the selected tab becomes a gradient pill that shows its label. */
@Composable
private fun NavPill(selected: Int, onSelect: (Int) -> Unit, items: List<Pair<ImageVector, Int>>, modifier: Modifier) {
    Surface(
        modifier.navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth(),
        shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp, shadowElevation = 14.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, (icon, label) ->
                val on = i == selected
                Row(
                    Modifier.clip(RoundedCornerShape(26.dp))
                        .then(if (on) Modifier.background(Brand.gradient) else Modifier)
                        .clickable { onSelect(i) }
                        .padding(horizontal = if (on) 16.dp else 12.dp, vertical = 11.dp)
                        .animateContentSize(tween(260)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(icon, stringResource(label),
                        tint = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (on) {
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(label), color = Color.White, fontSize = 13.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}
