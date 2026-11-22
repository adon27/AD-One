package com.adone.app.feature.webadmin.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.util.safely
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.webadmin.data.SiteView
import com.adone.app.feature.webadmin.data.ToolError
import com.adone.app.feature.webadmin.data.WebAdminRepository
import com.adone.app.feature.webadmin.data.WebStore
import com.adone.app.feature.webadmin.domain.AlertEvent
import com.adone.app.feature.webadmin.domain.Psi
import com.adone.app.feature.webadmin.domain.Report
import com.adone.app.feature.webadmin.domain.Site
import com.adone.app.feature.webadmin.domain.SiteForm
import com.adone.app.feature.webadmin.domain.SiteStatus
import com.adone.app.feature.webadmin.domain.ToolRequest
import com.adone.app.feature.webadmin.domain.Uptime
import com.adone.app.feature.webadmin.domain.WebSettings
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.domain.WebUrls
import com.adone.app.feature.webadmin.work.WebAdminMonitor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HubState(
    val loading: Boolean = true,
    val sites: List<SiteView> = emptyList(),
    val alerts: List<AlertEvent> = emptyList(),
    val settings: WebSettings = WebSettings(),
    /** Ids of the sites being checked right now. */
    val checking: Set<String> = emptySet(),
    val notice: String? = null,
) {
    val unread: Int get() = alerts.count { !it.read }
    fun count(status: SiteStatus): Int = sites.count { Uptime.status(it.site, it.data) == status }
}

/** Sites, their checks and the alerts feed, for the hub and the site screen. */
class WebAdminViewModel(private val repo: WebAdminRepository, private val appContext: Context) : ViewModel() {
    private val _state = MutableStateFlow(HubState())
    val state: StateFlow<HubState> = _state

    init {
        // Reloads whenever anything was written, by this screen or by the background worker.
        viewModelScope.launch {
            WebStore.revision.collectLatest {
                val data = safelyOrNull { repo.load() }
                if (data != null) _state.update { it.copy(loading = false, sites = data.sites, alerts = data.alerts, settings = data.settings) }
                else _state.update { it.copy(loading = false) }
            }
        }
    }

    fun notice(text: String?) = _state.update { it.copy(notice = text) }

    fun checkNow(site: Site) {
        if (site.id in _state.value.checking) return
        _state.update { it.copy(checking = it.checking + site.id) }
        viewModelScope.launch {
            val outcome = safely("The check could not be completed.") { repo.checkSite(site, background = false) }
            _state.update { it.copy(checking = it.checking - site.id, notice = outcome.messageOrNull() ?: it.notice) }
        }
    }

    fun checkAll() {
        val idle = _state.value.sites.map { it.site }.filter { it.id !in _state.value.checking }
        if (idle.isEmpty()) return
        _state.update { it.copy(checking = it.checking + idle.map { s -> s.id }) }
        viewModelScope.launch {
            try {
                repo.checkAll(idle) { done -> _state.update { it.copy(checking = it.checking - done.id) } }
            } finally {
                _state.update { it.copy(checking = it.checking - idle.map { s -> s.id }.toSet()) }
            }
        }
    }

    /** Saves a validated form. [existing] is the site being edited, or null for a new one. */
    fun save(form: SiteForm, existing: Site?, onSaved: () -> Unit) {
        viewModelScope.launch {
            val site = form.toSite(existing, WebAdminRepository.newId(), System.currentTimeMillis())
            val saved = safely("The site could not be saved.") { repo.saveSite(site) }
            when {
                saved.valueOrNull() == true -> {
                    WebAdminMonitor.ensureScheduled(appContext)
                    onSaved()
                    // A new site (or a new address) is checked at once, so the list never shows "unknown" for long.
                    if (existing == null || existing.url != site.url) checkNow(site)
                }
                saved.valueOrNull() == false -> notice("The list is full. Remove a site first.")
                else -> notice(saved.messageOrNull())
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            // The screen closes right after asking for the delete; the removal of the files must still finish.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                safely { repo.deleteSite(id) }.messageOrNull()?.let { notice(it) }
                WebAdminMonitor.ensureScheduled(appContext)
            }
        }
    }

    fun setAuthorised(host: String, authorised: Boolean) { viewModelScope.launch { safelyOrNull { repo.setAuthorised(host, authorised) } } }

    fun setPsiKey(key: String): Boolean {
        val k = key.trim()
        if (!Psi.validKey(k)) return false
        viewModelScope.launch { safelyOrNull { repo.setPsiKey(k) } }
        return true
    }

    fun markRead(id: String?) { viewModelScope.launch { safelyOrNull { repo.markRead(id) } } }
    fun clearAlerts() { viewModelScope.launch { safelyOrNull { repo.clearAlerts() } } }
}

data class ToolState(
    val running: Boolean = false,
    val progress: String = "",
    val error: String? = null,
    val report: Report? = null,
    /** Whether the host currently typed is one the owner confirmed he may test. */
    val authorised: Boolean = false,
    val host: String = "",
    val ranAt: Long = 0,
)

/** One tool run at a time; leaving the screen cancels it (the ViewModel's scope ends). */
class WebToolViewModel(private val repo: WebAdminRepository) : ViewModel() {
    private val _state = MutableStateFlow(ToolState())
    val state: StateFlow<ToolState> = _state
    private var job: Job? = null

    init {
        viewModelScope.launch { WebStore.revision.collectLatest { refreshAuthorised() } }
    }

    private suspend fun refreshAuthorised() {
        val host = _state.value.host
        val ok = host.isNotEmpty() && (safelyOrNull { repo.tools.isAuthorised(host) } ?: false)
        _state.update { it.copy(authorised = ok) }
    }

    /** Tells the model which address is typed, so the authorisation tick always belongs to that host. */
    fun input(text: String) {
        val host = WebUrls.hostOf(text).orEmpty()
        if (host == _state.value.host) return
        _state.update { it.copy(host = host, authorised = false) }
        viewModelScope.launch { refreshAuthorised() }
    }

    fun setAuthorised(value: Boolean) {
        val host = _state.value.host
        if (host.isEmpty()) return
        viewModelScope.launch { safelyOrNull { repo.setAuthorised(host, value) }; refreshAuthorised() }
    }

    suspend fun site(id: String): SiteView? = safelyOrNull { repo.site(id) }

    fun run(tool: WebTool, req: ToolRequest) {
        if (_state.value.running) return
        _state.update { it.copy(running = true, progress = "Starting", error = null) }
        job = viewModelScope.launch {
            val outcome = try {
                safely("The check could not be completed. Please try again.") { repo.runTool(tool, req) { line -> _state.update { it.copy(progress = line) } } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.update { it.copy(running = false, progress = "") }
                throw e
            }
            val report = outcome.valueOrNull()
            val failure = (outcome as? com.adone.app.core.util.Outcome.Failed)?.let { (it.error as? ToolError)?.message ?: it.message }
            _state.update { it.copy(running = false, progress = "", report = report ?: it.report.takeIf { failure == null }, error = failure, ranAt = System.currentTimeMillis()) }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.update { it.copy(running = false, progress = "", error = "Cancelled.") }
    }
}
