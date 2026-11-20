package com.adone.app.feature.wellbeing.data

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import com.adone.app.core.database.dao.AppLimitDao
import com.adone.app.core.database.dao.FocusSessionDao
import com.adone.app.core.database.entity.AppLimit
import com.adone.app.core.database.entity.FocusSession
import com.adone.app.core.datastore.Settings
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.wellbeing.domain.AppUsage
import com.adone.app.feature.wellbeing.domain.FocusInfo
import com.adone.app.feature.wellbeing.domain.FocusMachine
import com.adone.app.feature.wellbeing.domain.FocusStatus
import com.adone.app.feature.wellbeing.domain.UsageEvent
import com.adone.app.feature.wellbeing.domain.UsageEventKind
import com.adone.app.feature.wellbeing.domain.UsageMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class InstalledApp(val packageName: String, val label: String)

data class LabeledUsage(val packageName: String, val label: String, val millis: Long)

/** What the device reports about screen time. Days are epoch days; durations are millis. */
data class UsageSnapshot(
    /** Today's foreground time per package (home screen, system UI and AD ONE removed). */
    val todayByPackage: Map<String, Long>,
    val todayTotalMillis: Long,
    val topApps: List<LabeledUsage>,
    /** Last 7 days, oldest first, today last. */
    val daily: List<Pair<Long, Long>>,
)

fun FocusSession.info() = FocusInfo(id, startedAt, plannedMinutes, actualMinutes, completed)

class WellbeingRepository(
    private val context: Context,
    private val sessions: FocusSessionDao,
    private val limits: AppLimitDao,
    private val reminders: ReminderCenter,
    private val settings: SettingsStore,
) {
    constructor(c: AppContainer) : this(c.appContext, c.db.focusSessionDao(), c.db.appLimitDao(), c.reminderCenter, c.settings)

    fun observeSessions(): Flow<List<FocusSession>> = sessions.observeAll()
    fun observeLimits(): Flow<List<AppLimit>> = limits.observeAll()
    fun observeSettings(): Flow<Settings> = settings.settings

    suspend fun setScreenTimeGoal(minutes: Int) = settings.setScreenTimeGoal(minutes)

    // ── Screen time ──────────────────────────────────────────────────────────

    /** True when the user has granted "Usage access" to AD ONE in system settings. */
    fun hasUsageAccess(): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        when (ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT ->
                context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    } catch (e: Exception) {
        false
    }

    /** Never throws: an uninstalled or hidden package simply shows its package name. */
    fun labelOf(packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
    } catch (e: Exception) {
        packageName
    }

    private fun homePackage(): String? = try {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    } catch (e: Exception) {
        null
    }

    private fun readEvents(from: Long, to: Long): List<UsageEvent> {
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val result = ArrayList<UsageEvent>()
        val events = manager.queryEvents(from, to) ?: return emptyList()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            if (!events.getNextEvent(e)) break
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageEventKind.RESUME
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageEventKind.PAUSE
                UsageEvents.Event.ACTIVITY_STOPPED -> UsageEventKind.STOP
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN,
                UsageEvents.Event.DEVICE_SHUTDOWN -> UsageEventKind.SCREEN_OFF
                else -> null
            } ?: continue
            result += UsageEvent(e.packageName ?: "", e.timeStamp, kind)
        }
        return result
    }

    /** Reads the last 7 days of usage events and reduces them to today's apps and daily totals. */
    suspend fun loadUsage(): UsageSnapshot = withContext(Dispatchers.IO) {
        val today = Dates.today()
        val now = System.currentTimeMillis()
        val days = (today - 6..today).toList()
        val windows = days.map { d -> Dates.startOfDayMillis(d) to if (d == today) now else Dates.startOfDayMillis(d + 1) }
        val events = readEvents(windows.first().first, now)
        val own = context.packageName
        val home = homePackage()
        val keep = { pkg: String -> !UsageMath.isNoise(pkg, own, home) }

        val todayWindow = windows.last()
        val todayUsage = UsageMath.foregroundMillis(events, todayWindow.first, todayWindow.second).filterKeys(keep)
        val totals = UsageMath.dailyTotals(events, windows, keep)
        UsageSnapshot(
            todayByPackage = todayUsage,
            todayTotalMillis = UsageMath.totalMillis(todayUsage),
            topApps = UsageMath.topApps(todayUsage).map { u: AppUsage -> LabeledUsage(u.packageName, labelOf(u.packageName), u.millis) },
            daily = days.zip(totals),
        )
    }

    /** Apps with a launcher icon (visible through the manifest's MAIN/LAUNCHER query), without AD ONE itself. */
    suspend fun launchableApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .distinct()
                .filter { it != context.packageName }
                .map { InstalledApp(it, labelOf(it)) }
                .sortedBy { it.label.lowercase() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ── Focus ────────────────────────────────────────────────────────────────

    /** Starts a session now and schedules its end-of-session notification. Returns null if one is already running. */
    suspend fun startFocus(label: String, plannedMinutes: Int): FocusSession? {
        val now = System.currentTimeMillis()
        if (FocusMachine.active(sessions.getAll().map { it.info() }, now) != null) return null
        val session = FocusSession(label = label, startedAt = now, plannedMinutes = plannedMinutes)
        sessions.save(session)
        reminders.setFor(
            Routes.WELLBEING, session.id,
            title = "Focus session finished",
            note = if (label.isBlank()) "$plannedMinutes minutes of focus done." else "$label: $plannedMinutes minutes of focus done.",
            triggerAt = FocusMachine.endAt(session.info()),
        )
        return session
    }

    /**
     * Stops a running session early. [completed] = true records it as finished, false as cancelled.
     * A session cancelled before a full minute elapsed has nothing to record and is removed.
     */
    suspend fun stopFocus(id: String, completed: Boolean) {
        val session = sessions.get(id) ?: return
        val now = System.currentTimeMillis()
        if (FocusMachine.status(session.info(), now) != FocusStatus.ACTIVE) { reconcile(); return }
        reminders.clearFor(Routes.WELLBEING, id)
        val elapsed = FocusMachine.elapsedMinutes(session.info(), now)
        if (!completed && elapsed == 0) sessions.softDelete(id)
        else sessions.save(session.copy(actualMinutes = elapsed, completed = completed))
    }

    /** Records sessions that reached their end while the app was not running as completed. */
    suspend fun reconcile() {
        val now = System.currentTimeMillis()
        sessions.getAll().filter { FocusMachine.status(it.info(), now) == FocusStatus.EXPIRED }.forEach {
            sessions.save(it.copy(completed = true, actualMinutes = it.plannedMinutes))
        }
    }

    suspend fun renameSession(id: String, label: String) {
        sessions.get(id)?.let { sessions.save(it.copy(label = label)) }
    }

    suspend fun deleteSession(id: String) {
        sessions.softDelete(id)
        reminders.clearFor(Routes.WELLBEING, id)
    }

    // ── Limits ───────────────────────────────────────────────────────────────

    suspend fun saveLimit(limit: AppLimit) = limits.save(limit)
    suspend fun deleteLimit(id: String) = limits.softDelete(id)
}
