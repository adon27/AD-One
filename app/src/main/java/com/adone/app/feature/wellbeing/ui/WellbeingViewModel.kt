package com.adone.app.feature.wellbeing.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.AppLimit
import com.adone.app.core.database.entity.FocusSession
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.feature.wellbeing.data.InstalledApp
import com.adone.app.feature.wellbeing.data.UsageSnapshot
import com.adone.app.feature.wellbeing.data.WellbeingRepository
import com.adone.app.feature.wellbeing.data.info
import com.adone.app.feature.wellbeing.domain.FocusMachine
import com.adone.app.feature.wellbeing.domain.FocusStatus
import com.adone.app.feature.wellbeing.domain.LimitStatus
import com.adone.app.feature.wellbeing.domain.Limits
import com.adone.app.feature.wellbeing.domain.UsageMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the device told us last time we asked (on screen entry and on every resume). */
data class DeviceState(
    /** null until the first check has finished. */
    val hasAccess: Boolean? = null,
    val usage: UsageSnapshot? = null,
    val usageError: Boolean = false,
    val apps: List<InstalledApp> = emptyList(),
)

data class FocusRow(val session: FocusSession, val status: FocusStatus, val minutes: Int)

/** [status] is null when today's usage is unknown (usage access not granted). */
data class LimitRow(val limit: AppLimit, val status: LimitStatus?)

data class WellbeingUiState(
    val loading: Boolean = true,
    val device: DeviceState = DeviceState(),
    val goalMinutes: Int = 180,
    val active: FocusSession? = null,
    val history: List<FocusRow> = emptyList(),
    val focusWeekMinutes: Int = 0,
    val limits: List<LimitRow> = emptyList(),
)

data class FocusFormErrors(val label: String? = null, val minutes: String? = null) {
    val ok get() = label == null && minutes == null
}

data class LimitFormErrors(val app: String? = null, val minutes: String? = null) {
    val ok get() = app == null && minutes == null
}

class WellbeingViewModel(private val repo: WellbeingRepository) : ViewModel() {
    private val device = MutableStateFlow(DeviceState())

    val state: StateFlow<WellbeingUiState> =
        combine(repo.observeSessions(), repo.observeLimits(), repo.observeSettings(), device) { sessions, limits, settings, dev ->
            val now = System.currentTimeMillis()
            val infos = sessions.map { it.info() }
            val activeId = FocusMachine.active(infos, now)?.id
            val weekStart = Dates.startOfDayMillis(Dates.weekStart(Dates.today()))
            WellbeingUiState(
                loading = false,
                device = dev,
                goalMinutes = settings.screenTimeGoalMinutes,
                active = sessions.firstOrNull { it.id == activeId },
                history = sessions.filter { it.id != activeId }.map {
                    FocusRow(it, FocusMachine.status(it.info(), now), FocusMachine.countedMinutes(it.info(), now))
                }.filter { it.status != FocusStatus.ACTIVE },
                focusWeekMinutes = FocusMachine.minutesBetween(infos, weekStart, now, now),
                limits = limits.map { l ->
                    LimitRow(l, dev.usage?.let { Limits.status(it.todayByPackage[l.packageName] ?: 0L, l.dailyLimitMinutes) })
                },
            )
        }.stateInVm(viewModelScope, WellbeingUiState())

    /** Re-checks usage access and reloads device data; the screen calls it on every resume (including the first). */
    fun refresh() = viewModelScope.launch {
        repo.reconcile()
        val access = repo.hasUsageAccess()
        val usage = if (access) runCatching { repo.loadUsage() } else null
        val apps = repo.launchableApps()
        device.update {
            DeviceState(
                hasAccess = access,
                usage = usage?.getOrNull() ?: if (access) it.usage else null,
                usageError = usage?.isFailure == true,
                apps = apps,
            )
        }
    }

    fun saveGoal(raw: String): String? {
        val error = UsageMath.validateGoalMinutes(raw)
        if (error == null) viewModelScope.launch { repo.setScreenTimeGoal(raw.trim().toInt()) }
        return error
    }

    // ── Focus ──

    fun startFocus(label: String, minutes: String): FocusFormErrors {
        val errors = FocusFormErrors(
            label = if (label.trim().length > 60) "Label must be at most 60 characters" else null,
            minutes = FocusMachine.validatePlanned(minutes),
        )
        if (!errors.ok) return errors
        viewModelScope.launch { repo.startFocus(label.trim(), minutes.trim().toInt()) }
        return errors
    }

    fun finishFocus(id: String) = viewModelScope.launch { repo.stopFocus(id, completed = true) }
    fun cancelFocus(id: String) = viewModelScope.launch { repo.stopFocus(id, completed = false) }
    fun reconcile() = viewModelScope.launch { repo.reconcile() }
    fun deleteSession(id: String) = viewModelScope.launch { repo.deleteSession(id) }

    fun renameSession(id: String, label: String): String? {
        if (label.trim().length > 60) return "Label must be at most 60 characters"
        viewModelScope.launch { repo.renameSession(id, label.trim()) }
        return null
    }

    // ── Limits ──

    fun saveLimit(existing: AppLimit?, packageName: String?, minutes: String): LimitFormErrors {
        val current = state.value
        val app = current.device.apps.firstOrNull { it.packageName == packageName }
        val errors = LimitFormErrors(
            app = when {
                existing != null -> null
                packageName.isNullOrBlank() -> "Pick an app"
                current.limits.any { it.limit.packageName == packageName } -> "This app already has a limit"
                else -> null
            },
            minutes = Limits.validateMinutes(minutes),
        )
        if (!errors.ok) return errors
        val limit = existing?.copy(dailyLimitMinutes = minutes.trim().toInt())
            ?: AppLimit(packageName = packageName!!, appLabel = app?.label ?: packageName, dailyLimitMinutes = minutes.trim().toInt())
        viewModelScope.launch { repo.saveLimit(limit) }
        return errors
    }

    fun deleteLimit(id: String) = viewModelScope.launch { repo.deleteLimit(id) }
}
