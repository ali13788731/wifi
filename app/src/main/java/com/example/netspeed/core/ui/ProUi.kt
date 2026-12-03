package com.example.netspeed.core.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.netspeed.R
import com.example.netspeed.core.license.LicenseManager

/** The purchase manager of the running activity (null in previews). Lets any screen open the Pro dialog. */
val LocalLicense = compositionLocalOf<LicenseManager?> { null }

/** Small "PRO" pill shown next to a locked feature. */
@Composable
fun ProBadge(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.pro_name), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(Brand.gradient).padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

/** A settings row that is locked in the free version: title + PRO badge, opens the Pro dialog when tapped. */
@Composable
fun LockedRow(title: String, hint: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            if (hint != null) Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ProBadge()
    }
}

/**
 * Banner: "Upgrade to Pro" for free users, "Pro is active" for Pro users. Its own colours (not the app's blue),
 * a light band that keeps sweeping across, a pulsing star, and an orange buy button.
 */
@Composable
fun ProCard(isPro: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "procard")
    val sweep by t.animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart), label = "sweep")
    val pulse by t.animateFloat(0.92f, 1.12f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    val glow by t.animateFloat(0.25f, 0.6f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    val bg = if (isPro) Brush.linearGradient(listOf(Color(0xFF0E9F6E), Color(0xFF16A34A), Color(0xFF65A30D)))
    else Brush.linearGradient(listOf(Color(0xFF3B0A6B), Color(0xFF7A1FA2), Color(0xFFD6336C)))
    Box(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(bg).clickable(onClick = onClick)
            .drawWithContent {
                drawContent()
                // soft sparkles
                drawCircle(Color.White.copy(alpha = glow * .5f), radius = size.height * .5f, center = Offset(size.width * .92f, size.height * .1f))
                drawCircle(Color.White.copy(alpha = glow * .3f), radius = size.height * .28f, center = Offset(size.width * .75f, size.height * .95f))
                // light band sweeping across
                val x = size.width * sweep
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = .22f), Color.Transparent),
                        start = Offset(x - size.width * .18f, 0f), end = Offset(x + size.width * .18f, size.height)
                    )
                )
            }
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(46.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }
                        .clip(CircleShape).background(Color.White.copy(alpha = .2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (isPro) Icons.Rounded.CheckCircle else Icons.Rounded.Star, null, tint = Color(0xFFFFD34D), modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(if (isPro) R.string.pro_active else R.string.pro_card_title), color = Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Text(stringResource(if (isPro) R.string.pro_active_sub else R.string.pro_card_sub), color = Color.White.copy(alpha = .92f),
                        fontSize = 12.sp, lineHeight = 19.sp)
                }
            }
            if (!isPro) {
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier.fillMaxWidth().height(46.dp).clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(Color(0xFFFF9A3D), Color(0xFFFF6A00)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.lic_buy), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
    }
}

/** Full-page lock used for a whole Pro-only screen (usage statistics). */
@Composable
fun ProLockedScreen(featureText: Int, onUnlock: () -> Unit) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IconTile(Icons.Rounded.Lock, MaterialTheme.colorScheme.primary, 84.dp)
            Text(stringResource(featureText), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.pro_locked_body), fontSize = 14.sp, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onUnlock, Modifier.fillMaxWidth().height(52.dp)) {
                Text(stringResource(R.string.pro_unlock), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

/**
 * The upgrade dialog. [reason] is a string resource explaining which feature the user just tapped
 * (or null when opened from the banner). The purchase itself goes through Cafe Bazaar.
 */
@Composable
fun ProDialog(reason: Int?, onDismiss: () -> Unit) {
    val license = LocalLicense.current
    val ctx = LocalContext.current
    // bought (or found by a re-check) while the dialog is open: close it, the thank-you animation takes over
    LaunchedEffect(license?.state) { if (license?.state == LicenseManager.State.LICENSED) onDismiss() }
    val features = listOf(
        R.string.pro_feat_dual, R.string.pro_feat_limiter, R.string.pro_feat_cap, R.string.pro_feat_schedule,
        R.string.pro_feat_advanced, R.string.pro_feat_history, R.string.pro_feat_stats, R.string.pro_feat_more
    )
    val checking = license?.checking == true
    val err = MaterialTheme.colorScheme.error
    AppDialog(
        title = stringResource(R.string.pro_dialog_title), onDismiss = onDismiss,
        icon = Icons.Rounded.Star,
        body = {
            if (reason != null) Text(stringResource(reason), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 22.sp)
            Text(stringResource(R.string.pro_dialog_sub), fontSize = 13.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            features.forEach {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(it), Modifier.weight(1f), fontSize = 13.sp, lineHeight = 21.sp)
                }
            }
            when (license?.problem) {
                LicenseManager.State.NO_BAZAAR -> Text(stringResource(R.string.lic_no_bazaar), color = err, fontSize = 12.sp, lineHeight = 19.sp)
                LicenseManager.State.ERROR -> Text(stringResource(R.string.lic_failed), color = err, fontSize = 12.sp, lineHeight = 19.sp)
                LicenseManager.State.UNLICENSED -> Text(stringResource(R.string.lic_not_found), color = err, fontSize = 12.sp, lineHeight = 19.sp)
                else -> {}
            }
            license?.detail?.takeIf { license.problem == LicenseManager.State.ERROR }?.let {
                Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (checking) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.lic_checking), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        buttons = {
            Button({ license?.buy() }, Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(stringResource(R.string.lic_buy), fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
            OutlinedButton({ license?.check(byUser = true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !checking) {
                Text(stringResource(R.string.lic_recheck), fontSize = 14.sp, textAlign = TextAlign.Center)
            }
            if (license?.problem == LicenseManager.State.NO_BAZAAR) OutlinedButton({
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://cafebazaar.ir/download/bazaar.apk"))) }
            }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.lic_install_bazaar), textAlign = TextAlign.Center) }
            TextButton(onDismiss, Modifier.fillMaxWidth()) { Text(stringResource(R.string.not_now)) }
        }
    )
}
