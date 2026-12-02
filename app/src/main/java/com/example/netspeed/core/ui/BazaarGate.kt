package com.example.netspeed.core.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.netspeed.R
import com.example.netspeed.core.license.LicenseManager

/**
 * Blocking start-up screen. The app opens only after Cafe Bazaar answered over a working
 * internet connection; otherwise this page stays and offers "try again".
 */
@Composable
fun BazaarGate(gate: LicenseManager.Gate, onRetry: () -> Unit, onLogin: () -> Unit) {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (gate == LicenseManager.Gate.CHECKING) {
                CircularProgressIndicator()
                Text(stringResource(R.string.gate_checking), fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            } else {
                IconTile(
                    if (gate == LicenseManager.Gate.NO_INTERNET) Icons.Rounded.SignalCellularAlt else Icons.Rounded.Lock,
                    MaterialTheme.colorScheme.primary, 84.dp
                )
                Text(
                    stringResource(
                        when (gate) {
                            LicenseManager.Gate.NO_INTERNET -> R.string.gate_no_internet_title
                            LicenseManager.Gate.NO_BAZAAR -> R.string.gate_no_bazaar_title
                            LicenseManager.Gate.NEED_LOGIN -> R.string.gate_login_title
                            else -> R.string.gate_error_title
                        }
                    ),
                    fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center
                )
                Text(
                    stringResource(
                        when (gate) {
                            LicenseManager.Gate.NO_INTERNET -> R.string.gate_no_internet_body
                            LicenseManager.Gate.NO_BAZAAR -> R.string.gate_no_bazaar_body
                            LicenseManager.Gate.NEED_LOGIN -> R.string.gate_login_body
                            else -> R.string.gate_error_body
                        }
                    ),
                    fontSize = 14.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val login = gate == LicenseManager.Gate.NEED_LOGIN
                Button(if (login) onLogin else onRetry, Modifier.fillMaxWidth().height(52.dp)) {
                    Text(stringResource(if (login) R.string.gate_login else R.string.gate_retry), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                if (gate == LicenseManager.Gate.NO_BAZAAR) OutlinedButton({
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://cafebazaar.ir/download/bazaar.apk"))) }
                }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.lic_install_bazaar)) }
            }
        }
    }
}
