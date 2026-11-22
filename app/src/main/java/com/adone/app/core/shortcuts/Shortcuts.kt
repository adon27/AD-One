package com.adone.app.core.shortcuts

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.RemoteViews
import com.adone.app.R
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.TOOLS

/** Something a home-screen shortcut can open: a module or a tool. */
data class ShortcutTarget(val route: String, val title: String, val shortLabel: String)

/** Pure helpers (unit tested). */
object ShortcutText {
    /** Launchers show about 10 characters under an icon. */
    fun shortLabel(title: String): String {
        val cut = title.substringBefore(" (").substringBefore(" & ").trim()
        return if (cut.length <= 12) cut else cut.split(' ').first().take(12)
    }

    /** One or two letters for the icon: "Scan & Pay (UPI)" -> "SP", "Finance" -> "F". */
    fun initials(title: String): String {
        val words = title.substringBefore(" (").split(' ', '&').map { it.trim() }.filter { it.isNotEmpty() && it.first().isLetterOrDigit() }
        return when {
            words.isEmpty() -> "A"
            words.size == 1 -> words[0].take(1).uppercase()
            else -> (words[0].take(1) + words[1].take(1)).uppercase()
        }
    }
}

object Shortcuts {
    /** Every module and tool, in the order the app shows them. */
    val targets: List<ShortcutTarget> by lazy {
        MODULES.map { ShortcutTarget(it.route, it.title, label(it.route, it.title)) } +
            TOOLS.map { ShortcutTarget(it.route, it.title, label(it.route, it.title)) }
    }

    /** Names that say what the shortcut does in the few characters a home screen shows. */
    private val shortNames = mapOf(
        Routes.UPI to "Scan & Pay", Routes.CALENDAR to "Tasks", Routes.KNOWLEDGE to "Notes", Routes.AUTHENTICATOR to "2FA codes",
        Routes.SCANNER to "Scanner", Routes.RECORDER to "Recorder", Routes.HEALTH to "Health", Routes.SHOPPING to "Shopping",
        Routes.WELLBEING to "Wellbeing", Routes.PLACES to "Places", Routes.RELATIONSHIPS to "People",
    )
    private fun label(route: String, title: String) = shortNames[route] ?: ShortcutText.shortLabel(title)

    /** Shown when the app icon is long-pressed (launchers show four at most). */
    val appIconRoutes = listOf(Routes.UPI, Routes.CALENDAR, Routes.KNOWLEDGE, Routes.AUTHENTICATOR)

    /** The eight buttons of the home-screen widget. */
    val widgetRoutes = listOf(Routes.UPI, Routes.CALENDAR, Routes.KNOWLEDGE, Routes.AUTHENTICATOR, Routes.SCANNER, Routes.RECEIPTS, Routes.RECORDER, Routes.VAULT)

    fun target(route: String): ShortcutTarget? = targets.firstOrNull { it.route == route }

    /**
     * Opens the main screen on [route]. It goes through the normal entry point, so the app lock (when on)
     * is asked first, exactly as for a notification tap.
     */
    fun openIntent(context: Context, route: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("adone://open/$route"))
            .setClassName(context, "com.adone.app.MainActivity")
            .putExtra(Notifier.EXTRA_ROUTE, route)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** A round icon with the target's initials, in the app's colours. */
    fun icon(title: String): Icon {
        val size = 216 // adaptive icon canvas: 108 dp at 2x; the launcher masks it
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF000000.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFF0A84FF.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = 8f
        c.drawCircle(size / 2f, size / 2f, 60f, p)
        val text = ShortcutText.initials(title)
        p.style = Paint.Style.FILL; p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); p.textAlign = Paint.Align.CENTER
        p.textSize = if (text.length > 1) 52f else 64f
        c.drawText(text, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2f, p)
        return Icon.createWithAdaptiveBitmap(bmp)
    }

    private fun info(context: Context, t: ShortcutTarget): ShortcutInfo =
        ShortcutInfo.Builder(context, "open_${t.route}")
            .setShortLabel(t.shortLabel).setLongLabel(t.title).setIcon(icon(t.title)).setIntent(openIntent(context, t.route)).build()

    /** Publishes the app-icon shortcuts. Safe to call on every start; never throws. */
    fun publish(context: Context) {
        runCatching {
            val sm = context.getSystemService(ShortcutManager::class.java) ?: return
            sm.dynamicShortcuts = appIconRoutes.mapNotNull { target(it) }.take(sm.maxShortcutCountPerActivity.coerceAtLeast(1)).map { info(context, it) }
        }
    }

    fun canPin(context: Context): Boolean =
        runCatching { context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true }.getOrDefault(false)

    /** Asks the launcher to put a shortcut for [route] on the home screen. Returns false when the launcher cannot. */
    fun pin(context: Context, route: String): Boolean = runCatching {
        val t = target(route) ?: return false
        val sm = context.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported) false else sm.requestPinShortcut(info(context, t), null)
    }.getOrDefault(false)

    /** Asks the launcher to add the shortcuts widget. Returns false when the launcher cannot. */
    fun pinWidget(context: Context): Boolean = runCatching {
        val wm = AppWidgetManager.getInstance(context)
        if (!wm.isRequestPinAppWidgetSupported) false else wm.requestPinAppWidget(ComponentName(context, ShortcutsWidget::class.java), null, null)
    }.getOrDefault(false)
}

/** Home-screen widget: eight buttons that open the most used tools and modules directly. No data is shown on it. */
class ShortcutsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        try {
            val cells = intArrayOf(R.id.w1, R.id.w2, R.id.w3, R.id.w4, R.id.w5, R.id.w6, R.id.w7, R.id.w8)
            val views = RemoteViews(context.packageName, R.layout.widget_shortcuts)
            Shortcuts.widgetRoutes.mapNotNull { Shortcuts.target(it) }.take(cells.size).forEachIndexed { i, t ->
                views.setTextViewText(cells[i], t.shortLabel)
                views.setContentDescription(cells[i], "Open ${t.title}")
                views.setOnClickPendingIntent(
                    cells[i],
                    PendingIntent.getActivity(context, 100 + i, Shortcuts.openIntent(context, t.route), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                )
            }
            ids.forEach { manager.updateAppWidget(it, views) }
        } catch (t: Throwable) {
            // A widget update must never take the app's process down.
            runCatching { com.adone.app.core.resilience.CrashGuard.record(context, t, "widget", "Widget update skipped") }
        }
    }
}
