package com.adone.app.core.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Church
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.adone.app.core.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Top-level navigation routes. Each feature owns every route that starts with its prefix
 * (for example "finance", "finance/account/{id}") and registers them in its own NavGraphBuilder extension.
 * The same strings are used as `sourceModule` for reminders and as `module` in search hits.
 */
object Routes {
    const val HOME = "home"
    const val DASHBOARD = "dashboard"
    const val SEARCH = "search"
    const val SETTINGS = "settings"

    const val FINANCE = "finance"
    const val HEALTH = "health"
    const val HABITS = "habits"
    const val CALENDAR = "calendar"
    const val KNOWLEDGE = "knowledge"
    const val JOURNAL = "journal"
    const val VAULT = "vault"
    const val RELATIONSHIPS = "relationships"
    const val VEHICLE = "vehicle"
    const val SHOPPING = "shopping"
    const val TRAVEL = "travel"
    const val ASSISTANT = "assistant"
    const val SAFETY = "safety"
    const val WELLBEING = "wellbeing"

    // Phase 2 tools
    const val TOOLS = "tools"
    const val UPI = "upi"
    const val RECEIPTS = "receipts"
    const val AUTHENTICATOR = "authenticator"
    const val WALLET = "wallet"
    const val SCANNER = "scanner"
    const val PDF_TOOLS = "pdftools"
    const val IMAGE_TOOLS = "imagetools"
    const val RECORDER = "recorder"
    const val WEATHER = "weather"
    const val PLACES = "places"
    const val WEBADMIN = "webadmin"
    const val IT_TOOLS = "ittools"
    const val NET_TOOLS = "nettools"
    const val CLEANER = "cleaner"
    const val READING = "reading"
    const val SMS_CAPTURE = "smscapture"
    const val NEWS = "news"
    const val BRIEFING = "briefing"
    const val BILLS = "bills"
    const val LEND = "lend"
    const val EXPIRY = "expiry"
    const val SNIPPETS = "snippets"
    const val WORKLOG = "worklog"
    const val CLIENTS = "clients"
    const val RUNBOOKS = "runbooks"
    const val FAITH = "faith"
    const val AICHAT = "aichat"
}

data class ModuleInfo(val route: String, val title: String, val tagline: String, val icon: ImageVector)

/** The 14 feature modules shown in the module grid (the Dashboard itself is the 15th). */
val MODULES: List<ModuleInfo> = listOf(
    ModuleInfo(Routes.FINANCE, "Finance", "Accounts, spending, budgets", Icons.Filled.AccountBalanceWallet),
    ModuleInfo(Routes.HEALTH, "Health & Fitness", "Weight, water, sleep, workouts", Icons.Filled.FitnessCenter),
    ModuleInfo(Routes.HABITS, "Habits", "Daily routines and streaks", Icons.Filled.Repeat),
    ModuleInfo(Routes.CALENDAR, "Calendar & Tasks", "Events and to-dos", Icons.Filled.CalendarMonth),
    ModuleInfo(Routes.KNOWLEDGE, "Knowledge", "Notes, learning, flashcards", Icons.Filled.School),
    ModuleInfo(Routes.JOURNAL, "Journal", "Daily entries and mood", Icons.Filled.EditNote),
    ModuleInfo(Routes.FAITH, "Faith", "Bible, daily readings, prayers, Rosary, saints", Icons.Filled.Church),
    ModuleInfo(Routes.VAULT, "Vault", "Encrypted secrets", Icons.Filled.Lock),
    ModuleInfo(Routes.RELATIONSHIPS, "Relationships", "People, birthdays, contact log", Icons.Filled.People),
    ModuleInfo(Routes.VEHICLE, "Vehicles", "Fuel, service, documents", Icons.Filled.DirectionsCar),
    ModuleInfo(Routes.SHOPPING, "Shopping & Home", "Lists, inventory, chores", Icons.Filled.ShoppingCart),
    ModuleInfo(Routes.TRAVEL, "Travel", "Trips, itinerary, packing", Icons.Filled.Flight),
    ModuleInfo(Routes.ASSISTANT, "Assistant", "Reminders and quick capture", Icons.Filled.AutoAwesome),
    ModuleInfo(Routes.SAFETY, "Safety", "SOS, contacts, check-ins", Icons.Filled.HealthAndSafety),
    ModuleInfo(Routes.WELLBEING, "Digital Wellbeing", "Screen time and focus", Icons.Filled.PhoneAndroid),
)

/** A tool on the Tools tab. [group] is the section heading it appears under. */
data class ToolInfo(val route: String, val title: String, val tagline: String, val icon: ImageVector, val group: String)

val TOOLS: List<ToolInfo> = listOf(
    ToolInfo(Routes.UPI, "Scan & Pay (UPI)", "Scan a QR, pay in your UPI app, log it", Icons.Filled.QrCodeScanner, "Money"),
    ToolInfo(Routes.RECEIPTS, "Receipts", "Scan a bill, keep a digital copy", Icons.Filled.ReceiptLong, "Money"),
    ToolInfo(Routes.AUTHENTICATOR, "Authenticator", "Two-factor codes, import and export", Icons.Filled.Password, "Security"),
    ToolInfo(Routes.WALLET, "ID Wallet", "Encrypted copies of your IDs and cards", Icons.Filled.Badge, "Security"),
    ToolInfo(Routes.SCANNER, "Document Scanner", "Scan paper into clean PDFs", Icons.Filled.DocumentScanner, "Documents"),
    ToolInfo(Routes.PDF_TOOLS, "PDF Tools", "Merge, split, compress, convert", Icons.Filled.PictureAsPdf, "Documents"),
    ToolInfo(Routes.IMAGE_TOOLS, "Image Tools", "Resize, compress, convert, crop", Icons.Filled.Image, "Documents"),
    ToolInfo(Routes.RECORDER, "Voice Recorder", "High-quality stereo recording", Icons.Filled.Mic, "Everyday"),
    ToolInfo(Routes.WEATHER, "Weather", "Forecast for any place", Icons.Filled.WbSunny, "Everyday"),
    ToolInfo(Routes.PLACES, "Places & Navigation", "Saved places, open in your maps app", Icons.Filled.Place, "Everyday"),
    ToolInfo(Routes.NEWS, "Daily News", "Headlines for Kerala, India and the world", Icons.Filled.Newspaper, "Read"),
    ToolInfo(Routes.SMS_CAPTURE, "Bank SMS", "Turn bank messages into Finance entries", Icons.Filled.Sms, "Money"),
    ToolInfo(Routes.READING, "Reading Corner", "Five ideas a day from great books", Icons.Filled.AutoStories, "Read"),
    ToolInfo(Routes.CLEANER, "Storage Cleaner", "Junk, duplicates, large files, folder sizes", Icons.Filled.CleaningServices, "Device"),
    ToolInfo(Routes.NET_TOOLS, "Network Diagnostics", "Speed test, ping, DNS, Wi-Fi and more", Icons.Filled.NetworkCheck, "IT & Network"),
    ToolInfo(Routes.IT_TOOLS, "IT Toolbox", "Hashes, JSON, JWT, regex, logs, SSH and more", Icons.Filled.Terminal, "IT & Network"),
    ToolInfo(Routes.WEBADMIN, "Websites & Security", "Uptime, SSL, DNS, mail and security checks for your sites", Icons.Filled.Language, "IT & Network"),
    ToolInfo(Routes.AICHAT, "Apertus AI", "Private AI chat that runs on your phone", Icons.Filled.SmartToy, "Everyday"),
    ToolInfo(Routes.BRIEFING, "Today", "Your day at a glance: what is due, late and expiring", Icons.Filled.Today, "Everyday"),
    ToolInfo(Routes.EXPIRY, "Expiring soon", "Insurance, licence, passport, PUC and every renewal date", Icons.Filled.HourglassBottom, "Everyday"),
    ToolInfo(Routes.SNIPPETS, "Snippets", "Text you paste often, one tap to copy", Icons.Filled.ContentPaste, "Everyday"),
    ToolInfo(Routes.BILLS, "Bills & Subscriptions", "What is due, what it costs each month", Icons.Filled.Autorenew, "Money"),
    ToolInfo(Routes.LEND, "Split & Lend", "Who owes whom, split a bill, send a reminder", Icons.Filled.Groups, "Money"),
    ToolInfo(Routes.WORKLOG, "Work Log", "Track time per client and export a summary", Icons.Filled.Timer, "Work"),
    ToolInfo(Routes.CLIENTS, "Clients & Servers", "Hosts, sites, renewals and notes per client", Icons.Filled.Dns, "Work"),
    ToolInfo(Routes.RUNBOOKS, "Runbooks", "Reusable step-by-step checklists", Icons.Filled.Checklist, "Work"),
)
/** Creates a ViewModel whose dependencies come from the [AppContainer]. */
@Composable
inline fun <reified VM : ViewModel> adViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = LocalAppContainer.current
    return viewModel(key = key, factory = viewModelFactory { initializer { create(container) } })
}

/** Standard way to expose a Flow from a ViewModel. */
fun <T> Flow<T>.stateInVm(scope: CoroutineScope, initial: T): StateFlow<T> =
    flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), initial)

@Composable
fun <T> StateFlow<T>.collectState(): androidx.compose.runtime.State<T> = collectAsStateWithLifecycle()
