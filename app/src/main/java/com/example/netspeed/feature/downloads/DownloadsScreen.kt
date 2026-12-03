package com.example.netspeed.feature.downloads

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.netspeed.R
import com.example.netspeed.core.database.DownloadEntity
import com.example.netspeed.core.ui.AppDialog
import com.example.netspeed.core.ui.AppViewModel
import com.example.netspeed.core.ui.Dot
import com.example.netspeed.core.ui.DownloadCard
import com.example.netspeed.core.ui.LocalNetColors
import com.example.netspeed.core.ui.Pill
import com.example.netspeed.core.ui.IconTile

private val ACTIVE = setOf("RUNNING", "PROBING", "VERIFYING")

/** Every download, grouped into named sections: downloading, queued, paused, failed, completed. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(vm: AppViewModel, onOpenFile: (String) -> Unit, onShare: (String) -> Unit) {
    val all by vm.downloads.collectAsState()
    val live by vm.live.collectAsState()
    val list = all.filter { it.status != "CANCELED" }
    var toDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    var tab by rememberSaveable { mutableStateOf("ALL") }
    var blocked by remember { mutableStateOf<String?>(null) }
    // Starting / continuing needs at least one network (Pro without single-network mode: both): say which is off.
    val guard: (() -> Unit) -> Unit = { action -> vm.missingNetwork()?.let { blocked = it } ?: action() }

    // One clearly named section per state, always in the same order. Empty sections are not drawn.
    val sections = listOf(
        Section("ACTIVE", R.string.dl_sec_active, list.filter { it.status in ACTIVE }),
        Section("QUEUED", R.string.dl_sec_queued, list.filter { it.status == "QUEUED" }),
        Section("PAUSED", R.string.dl_sec_paused, list.filter { it.status == "PAUSED" }),
        Section("FAILED", R.string.dl_sec_failed, list.filter { it.status == "FAILED" }),
        Section("DONE", R.string.dl_sec_done, list.filter { it.status == "COMPLETED" }.sortedByDescending { it.completedAt })
    )
    val nActive = sections.firstOrNull { it.key == "ACTIVE" }?.items?.size ?: 0
    val nPaused = sections.firstOrNull { it.key == "PAUSED" }?.items?.size ?: 0

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 0.dp)) {
            Text(stringResource(R.string.nav_downloads), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            if (list.isNotEmpty()) Text(
                stringResource(R.string.dl_summary, list.size), fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Stop-all / resume-all exist only while there is something to stop or resume.
        AnimatedVisibility(
            visible = nActive > 0 || nPaused > 0,
            enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 0.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (nActive > 0) FilledTonalButton({ vm.manager.pauseAll() }, Modifier.weight(1f), shape = CircleShape) {
                    Icon(Icons.Rounded.Pause, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.pause_all_btn), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                if (nPaused > 0) Button({ guard { vm.manager.resumeAll() } }, Modifier.weight(1f), shape = CircleShape) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.resume_all_btn), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // One tab per state, always visible with its count. Tapping a tab shows only that part.
        val tabOrder = listOf("ACTIVE", "DONE", "FAILED", "QUEUED", "PAUSED")
        val tabs = listOf("ALL" to R.string.dl_tab_all) + sections.sortedBy { tabOrder.indexOf(it.key) }.map { it.key to it.title }
        LazyRow(
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(tabs, key = { it.first }) { (k, label) ->
                val n = if (k == "ALL") list.size else sections.first { it.key == k }.items.size
                FilterChip(
                    tab == k, { tab = k },
                    { Text(stringResource(label) + "  " + com.example.netspeed.core.common.Format.n(n), maxLines = 1) }
                )
            }
        }
        val visible = if (tab == "ALL") sections.filter { it.items.isNotEmpty() } else sections.filter { it.key == tab && it.items.isNotEmpty() }

        if (visible.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                IconTile(Icons.Rounded.CloudDownload, MaterialTheme.colorScheme.primary, 84.dp)
                Spacer(Modifier.height(18.dp))
                Text(stringResource(if (list.isEmpty()) R.string.dl_empty_title else R.string.dl_empty_tab), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                if (list.isEmpty()) Text(
                    stringResource(R.string.dl_empty_hint), fontSize = 13.sp, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else LazyColumn(
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            visible.forEach { sec ->
                if (tab == "ALL") item(key = "h_" + sec.key) { SectionHeader(sec) }
                items(sec.items, key = { it.id }) { e ->
                    Box(Modifier.animateItemPlacement()) {
                        DownloadCard(
                            e, live[e.id],
                            onPause = { vm.manager.pause(e.id) }, onResume = { guard { vm.manager.resume(e.id) } },
                            onCancel = { vm.manager.cancel(e.id) }, onRetry = { guard { vm.manager.retry(e.id) } },
                            onOpen = { e.resultUri?.let(onOpenFile) }, onShare = { e.resultUri?.let(onShare) },
                            onDelete = { toDelete = e }
                        )
                    }
                }
            }
        }
    }

    blocked?.let { com.example.netspeed.core.ui.NetBlockedDialog(it, { vm.settingsRequest = "downloads" }) { blocked = null } }

    toDelete?.let { e ->
        var alsoFile by remember { mutableStateOf(false) }
        AppDialog(
            title = stringResource(R.string.remove_from_list), onDismiss = { toDelete = null },
            icon = Icons.Rounded.Delete, iconTint = MaterialTheme.colorScheme.error,
            body = {
                Text(e.fileName, fontSize = 14.sp, lineHeight = 22.sp)
                if (e.resultUri != null) Row(
                    Modifier.fillMaxWidth().clickable { alsoFile = !alsoFile }, verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(alsoFile, { alsoFile = it })
                    Text(stringResource(R.string.delete_file), fontSize = 14.sp)
                }
            },
            buttons = {
                Button({ vm.manager.remove(e.id, alsoFile); toDelete = null }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.delete))
                }
                TextButton({ toDelete = null }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

private class Section(val key: String, val title: Int, val items: List<DownloadEntity>)

/** "Downloading  3" style title that starts every group. */
@Composable
private fun SectionHeader(sec: Section) {
    val c = LocalNetColors.current
    val cs = MaterialTheme.colorScheme
    val color = when (sec.key) {
        "ACTIVE" -> cs.primary; "QUEUED" -> cs.onSurfaceVariant; "PAUSED" -> c.warn; "FAILED" -> cs.error; else -> c.ok
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(color, 10.dp)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(sec.title), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        Pill(com.example.netspeed.core.common.Format.n(sec.items.size), color)
    }
}
