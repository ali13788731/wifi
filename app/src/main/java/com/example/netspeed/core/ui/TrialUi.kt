package com.example.netspeed.core.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.netspeed.R
import com.example.netspeed.core.common.Format
import com.example.netspeed.core.license.LicenseManager
import com.example.netspeed.core.trial.Quota
import com.example.netspeed.core.trial.QuotaState
import com.example.netspeed.core.trial.Trial
import com.example.netspeed.core.trial.TrialStatus
import com.farsitel.bazaar.BazaarClientProxy
import kotlinx.coroutines.delay

private fun android.content.Context.findComponentActivity(): ComponentActivity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Shown at EVERY start of the app until the Bazaar account is verified and its saved usage was read
 * from the cloud. No internet = the app stays here and continues by itself when the phone is online.
 */
@Composable
fun TrialGateScreen() {
    val ctx = LocalContext.current
    val act = ctx.findComponentActivity()
    val st by Trial.state.collectAsState()
    val license = LocalLicense.current
    val checkingPurchase = license?.state == LicenseManager.State.CHECKING

    LaunchedEffect(Unit) {
        if (!Trial.isReady && Trial.state.value.status != TrialStatus.Checking) act?.let { Trial.refresh(it) }
    }
    // Offline: keep trying quietly, the app opens by itself as soon as the internet is back.
    LaunchedEffect(st.offline) {
        while (Trial.state.value.offline && !Trial.isReady) {
            delay(3000)
            license?.recheckIfNeeded()          // a Pro owner is let in as soon as the purchase is confirmed
            act?.let { Trial.refresh(it) }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        license?.recheckIfNeeded()
        act?.let { Trial.refresh(it) }
    }

    val busy = st.status == TrialStatus.Checking || checkingPurchase
    val needBazaar = st.status == TrialStatus.NeedBazaar
    val btnText = stringResource(
        when {
            needBazaar -> R.string.gate_install
            st.offline || st.error -> R.string.gate_retry
            else -> R.string.gate_login
        }
    )
    val bodyRes = when {
        needBazaar -> R.string.gate_need_bazaar
        checkingPurchase -> R.string.gate_checking_purchase
        busy -> R.string.gate_checking
        st.offline -> R.string.gate_offline
        st.error -> R.string.gate_error
        else -> R.string.gate_body
    }

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 24.dp)
    ) {
        Column(Modifier.fillMaxWidth().align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(Icons.Rounded.CloudSync, MaterialTheme.colorScheme.primary, 96.dp)
            Spacer(Modifier.height(28.dp))
            Text(stringResource(R.string.gate_title), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(bodyRes), fontSize = 14.sp, lineHeight = 24.sp, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (busy || st.offline) {
                Spacer(Modifier.height(24.dp))
                CircularProgressIndicator(Modifier.width(30.dp).height(30.dp), strokeWidth = 3.dp)
            }
        }
        if (!busy) {
            Button(
                {
                    when {
                        needBazaar -> BazaarClientProxy.showInstallBazaarView(ctx)
                        st.offline || st.error -> { license?.recheckIfNeeded(); act?.let { Trial.refresh(it) } }
                        else -> {
                            val i = Trial.signInIntent(ctx)
                            if (i != null) launcher.launch(i) else act?.let { Trial.refresh(it) }
                        }
                    }
                },
                Modifier.fillMaxWidth().height(54.dp).align(Alignment.BottomCenter)
            ) { Text(btnText, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
}

/**
 * Home card of a FREE user: how much of the one-time 500 MB Wi-Fi + mobile trial is used, live and exact.
 * When the trial is over it explains that downloads continue with one network and offers Pro.
 */
@Composable
fun TrialCard(onUpgrade: () -> Unit, modifier: Modifier = Modifier) {
    val q by Quota.state.collectAsState()
    val c = LocalNetColors.current
    SoftCard(modifier) {
        Column(Modifier.clickable(onClick = onUpgrade).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Star, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(if (q.exhausted) R.string.trial_done_title else R.string.trial_title),
                    Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp
                )
                ProBadge()
            }
            if (!q.exhausted) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    Column {
                        Text(stringResource(R.string.trial_used), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(Format.bytes(q.used), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = c.mobile)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(stringResource(R.string.trial_left), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(Format.bytes(q.remaining), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = c.ok)
                    }
                }
                Spacer(Modifier.height(10.dp))
                SlimProgress(q.fraction)
                Text(
                    stringResource(R.string.trial_of, Format.bytes(q.used), Format.bytes(q.limit), Format.pct((q.fraction * 100).toInt())),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
                )
                Text(
                    stringResource(R.string.trial_note), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                Text(
                    stringResource(R.string.trial_done_body, Format.bytes(q.limit)), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}
