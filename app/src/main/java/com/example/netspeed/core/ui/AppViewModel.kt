package com.example.netspeed.core.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netspeed.core.common.LinkDetector
import com.example.netspeed.core.common.Settings
import com.example.netspeed.core.common.SettingsRepository
import com.example.netspeed.core.database.DownloadEntity
import com.example.netspeed.core.downloader.DownloadManager
import com.example.netspeed.core.downloader.NetworkMode
import com.example.netspeed.core.downloader.ProbeResult
import com.example.netspeed.core.downloader.RequestOptions
import com.example.netspeed.core.license.LicenseManager
import com.example.netspeed.core.license.ProState
import com.example.netspeed.core.network.NetworkManager
import com.example.netspeed.core.storage.StorageHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed class AddState {
    object Idle : AddState()
    object Checking : AddState()
    data class Ready(
        val url: String, val probe: ProbeResult, val opts: RequestOptions,
        /** The same link is already in the list: not an error, the user gets a numbered new name instead. */
        val duplicate: Boolean = false, val suggestedName: String? = null
    ) : AddState()
    /** [code]: INVALID_URL, NO_WIFI, NO_MOBILE, NO_BOTH, AUTH, UNREACHABLE, RANGE_UNSUPPORTED, RANGE_INVALID, HTTP_<n> */
    data class Error(val code: String) : AddState()
}

@HiltViewModel
class AppViewModel @Inject constructor(
    val manager: DownloadManager,
    private val netManager: NetworkManager,
    private val settingsRepo: SettingsRepository,
    val storage: StorageHelper,
    val pro: ProState,
    val license: LicenseManager
) : ViewModel() {

    /** true = DualNet Pro is active (see [ProState]). */
    val isPro: StateFlow<Boolean> = pro.isPro

    val settings: StateFlow<Settings> =
        settingsRepo.flow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val downloads: StateFlow<List<DownloadEntity>> =
        manager.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val live = manager.live
    val net = netManager.state
    val speedHistory = manager.speedHistory

    var addState by mutableStateOf<AddState>(AddState.Idle)
        private set

    /** null when both networks are on; otherwise the code of what is missing (see Texts.blocked). */
    fun missingNetwork(): String? = manager.missingNetwork()

    /** Set by dialogs/sheets that want to send the user to a settings page (e.g. "downloads"). */
    var settingsRequest by mutableStateOf<String?>(null)

    private fun norm(u: String) = u.trim().substringBefore('#').trimEnd('/')

    /** True when this link is already in the list (finished ones count only while their file still exists). */
    private fun isDuplicate(vararg urls: String): Boolean {
        val set = urls.map { norm(it) }.toSet()
        return downloads.value.any { e ->
            (norm(e.url) in set || norm(e.finalUrl) in set) && when (e.status) {
                "CANCELED" -> false
                "COMPLETED" -> storage.exists(e.resultUri)
                else -> true
            }
        }
    }

    private fun nameFromUrl(u: String): String =
        u.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { "download.bin" }

    private fun nameTaken(n: String) = downloads.value.any { it.status != "CANCELED" && it.fileName.equals(n, ignoreCase = true) }

    /** "movie.mp4" -> "movie (1).mp4", then "movie (2).mp4" ...: the first number whose name is not used yet. */
    private fun numberedName(name: String): String {
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty() || it.length > 8) "" else ".$it" }
        val base = (if (ext.isEmpty()) name else name.dropLast(ext.length)).replace(Regex(" \\(\\d+\\)$"), "")
        var i = 1
        while (nameTaken("$base ($i)$ext")) i++
        return "$base ($i)$ext"
    }

    /** The app is on screen: keep both networks visible and fix a stale state (see [NetworkManager.setForeground]). */
    fun netForeground(on: Boolean) = netManager.setForeground(on)

    fun resetAdd() { addState = AddState.Idle }

    fun inspect(url: String, opts: RequestOptions) {
        val u = url.trim()
        if (!(u.startsWith("http://", true) || u.startsWith("https://", true)) ||
            u.length < 11 || u.contains(' ')) {
            addState = AddState.Error("INVALID_URL"); return
        }
        // Needs Wi-Fi AND mobile data (or one of them if the user allowed it): say exactly what is missing.
        manager.missingNetwork()?.let { addState = AddState.Error(it); return }
        addState = AddState.Checking
        viewModelScope.launch {
            val p = manager.inspect(u, opts)
            addState = when {
                p.authRequired -> AddState.Error("AUTH")
                // No verified HTTP Range = no dual-network download = the app refuses the link.
                !p.canMultiPart -> AddState.Error(if (p.code == "OK") "RANGE_UNSUPPORTED" else p.code)
                // Same link again: say so, and offer the same file under a numbered name: "name (1).ext", "(2)", ...
                isDuplicate(u, p.finalUrl) ->
                    AddState.Ready(u, p, opts, duplicate = true, suggestedName = numberedName(p.fileName ?: nameFromUrl(u)))
                else -> AddState.Ready(u, p, opts)
            }
        }
    }

    /** Only called after the user explicitly confirmed in the add sheet. */
    fun confirmAdd(r: AddState.Ready, name: String, delayMs: Long): Boolean {
        // a repeated link always gets a free numbered name, even when the user kept or typed a name already in use
        val finalName = if (r.duplicate) {
            val wanted = name.ifBlank { r.suggestedName ?: r.probe.fileName ?: nameFromUrl(r.url) }
            if (nameTaken(wanted)) numberedName(wanted) else wanted
        } else name.ifBlank { null }
        viewModelScope.launch {
            manager.add(
                r.url, r.probe, r.opts, nameOverride = finalName,
                requestedAt = if (delayMs > 0) System.currentTimeMillis() + delayMs else 0
            )
            addState = AddState.Idle
        }
        return true
    }

    /**
     * Silent check used for links found in the clipboard: true only when the link is really a
     * downloadable file (known file type, or the server answers with a non-HTML file).
     */
    suspend fun isDownloadable(url: String): Boolean {
        if (LinkDetector.looksLikeFile(url)) return true
        val p = runCatching { manager.inspect(url, RequestOptions()) }.getOrNull() ?: return false
        if (p.authRequired) return true
        val html = p.mimeType?.contains("html", ignoreCase = true) == true
        val fileLike = p.canMultiPart || (p.totalBytes > 0 && p.code in setOf("OK", "RANGE_UNSUPPORTED", "RANGE_INVALID"))
        return !html && fileLike
    }

    fun set(block: suspend SettingsRepository.() -> Unit) { viewModelScope.launch { settingsRepo.block() } }
}
