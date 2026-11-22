package com.adone.app.feature.vault.autofill

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.Presentations
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import com.adone.app.AdOneApp
import com.adone.app.R
import com.adone.app.core.di.AppContainer
import com.adone.app.core.resilience.CrashGuard
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Names of the extras AD ONE's own autofill screens are started with. */
internal object AutofillExtras {
    const val PACKAGE = "adone.autofill.package"
    const val WEB_DOMAIN = "adone.autofill.web_domain"
    const val WEB_SCHEME = "adone.autofill.web_scheme"
    const val USERNAME_ID = "adone.autofill.username_id"
    const val PASSWORD_ID = "adone.autofill.password_id"
    const val SAVE_TOKEN = "adone.autofill.save_token"
}

/**
 * A login the user asked to save, waiting for [AutofillSaveActivity]. Held in this process's memory only: the
 * intent that opens the save screen carries a random token, never the username or password, so nothing readable
 * passes through the system or is written anywhere. Lost (harmlessly) if the process ends first.
 */
internal class PendingSave(val target: AutofillTarget, val username: String, password: CharArray) {
    val createdAt: Long = SystemClock.elapsedRealtime()
    private var password: CharArray? = password

    /** Hands the password over once; the buffer it came in is overwritten. */
    @Synchronized
    fun takePassword(): String {
        val p = password ?: return ""
        val s = String(p)
        p.fill('\u0000')
        password = null
        return s
    }

    @Synchronized
    fun wipe() {
        password?.fill('\u0000')
        password = null
    }
}

internal object AutofillPendingSaves {
    const val MAX_AGE_MS = 2 * 60 * 1000L
    private var token: String? = null
    private var save: PendingSave? = null

    /** Keeps [s] (replacing and wiping any earlier one) and returns the token that claims it. */
    @Synchronized
    fun put(s: PendingSave): String {
        save?.wipe()
        val t = UUID.randomUUID().toString()
        token = t
        save = s
        return t
    }

    /** The pending save for [t], exactly once; null when it is unknown, already taken or too old. */
    @Synchronized
    fun take(t: String?): PendingSave? {
        val s = save
        if (t == null || s == null || t != token) return null
        token = null
        save = null
        if (SystemClock.elapsedRealtime() - s.createdAt > MAX_AGE_MS) {
            s.wipe()
            return null
        }
        return s
    }

    /** Forgets the save for [t] if nobody claimed it. */
    @Synchronized
    fun expire(t: String) {
        if (t != token) return
        save?.wipe()
        token = null
        save = null
    }
}

/**
 * Offers logins from the vault to other apps and browsers, and offers to save new ones.
 *
 * This service never reads the vault: it is locked, and its key only works after the user authenticates. It
 * answers with ONE locked entry ("Fill from AD ONE vault") that opens [AutofillAuthActivity], where the user
 * unlocks and chooses. So nothing about the vault's contents is revealed to the app being filled.
 *
 * Nothing may be thrown out of the callbacks (the system would treat that as an app crash), and no field value
 * or secret is ever logged: failures are recorded by exception type and place only.
 */
class AdOneAutofillService : AutofillService() {
    private companion object {
        /** Distinct request code per PendingIntent, so a new request never rewrites the extras of one still on screen. */
        val requestCodes = AtomicInteger((System.nanoTime() and 0x0fffffff).toInt())
    }

    /** Null in safe mode or when storage is unavailable: autofill then offers nothing. */
    private fun containerOrNull(): AppContainer? {
        if (CrashGuard.isSafeMode(this)) return null
        return (application as? AdOneApp)?.containerOrNull
    }

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val response = try {
            buildFillResponse(request)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "autofill", "Fill request skipped: nothing was offered")
            null
        }
        try {
            callback.onSuccess(response)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "autofill", "Fill reply was not accepted by the system")
        }
    }

    private fun buildFillResponse(request: FillRequest): FillResponse? {
        val container = containerOrNull() ?: return null
        val structure = request.fillContexts.lastOrNull()?.structure ?: return null
        val pkg = structure.activityComponent?.packageName ?: return null
        // AD ONE never fills itself: its own fields include the vault form.
        if (pkg.isEmpty() || pkg == packageName) return null
        // Without a screen lock the vault cannot hold anything.
        if (!container.vaultSession.isDeviceSecure()) return null

        val parsed = StructureReader.read(structure, keepValues = false)
        val form = FieldDetector.detect(parsed.nodes) ?: return null
        val usernameId = parsed.idOf(form.username)
        val passwordId = parsed.idOf(form.password)
        if (usernameId == null && passwordId == null) return null

        val builder = FillResponse.Builder()
        var useful = false
        if (form.canFill) {
            val intent = Intent(this, AutofillAuthActivity::class.java)
                .putExtra(AutofillExtras.PACKAGE, pkg)
                .putExtra(AutofillExtras.WEB_DOMAIN, form.webDomain)
                .putExtra(AutofillExtras.WEB_SCHEME, form.webScheme)
                .putExtra(AutofillExtras.USERNAME_ID, usernameId)
                .putExtra(AutofillExtras.PASSWORD_ID, passwordId)
            // Mutable because the system adds its own extras when it sends this; the intent is explicit and the
            // activity is not exported, so no other app can start or redirect it.
            val sender = PendingIntent.getActivity(
                this, requestCodes.incrementAndGet(), intent, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE,
            ).intentSender
            builder.addDataset(lockedDataset(sender, usernameId, passwordId))
            useful = true
        }
        if (form.canSave && passwordId != null) {
            var type = SaveInfo.SAVE_DATA_TYPE_PASSWORD
            if (usernameId != null) type = type or SaveInfo.SAVE_DATA_TYPE_USERNAME
            val save = SaveInfo.Builder(type, arrayOf(passwordId))
            if (usernameId != null) save.setOptionalIds(arrayOf(usernameId))
            // Many apps and all single-page sites never "finish" the sign-in screen; they just hide the fields.
            save.setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
            builder.setSaveInfo(save.build())
            useful = true
        }
        return if (useful) builder.build() else null
    }

    /** The single entry shown under the field. It holds no values: they are supplied by [AutofillAuthActivity] after unlocking. */
    private fun lockedDataset(sender: IntentSender, usernameId: AutofillId?, passwordId: AutofillId?): Dataset {
        val row = AutofillRows.row(packageName, "Fill from AD ONE vault", "Unlock to choose a login")
        val dataset = Dataset.Builder(Presentations.Builder().setMenuPresentation(row).build())
            .setId("adone_locked")
            .setAuthentication(sender)
        // No value (it is not known yet) and filtering switched off, so the entry stays visible while the user types.
        val placeholder = Field.Builder().setFilter(null).build()
        if (usernameId != null) dataset.setField(usernameId, placeholder)
        if (passwordId != null) dataset.setField(passwordId, placeholder)
        return dataset.build()
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val sender = try {
            buildSave(request)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "autofill", "Save request skipped: nothing was saved")
            null
        }
        try {
            if (sender != null) callback.onSuccess(sender) else callback.onSuccess()
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "autofill", "Save reply was not accepted by the system")
        }
    }

    /** Collects what the user typed into memory and returns the sender that opens the save screen; null when there is nothing to save. */
    private fun buildSave(request: SaveRequest): IntentSender? {
        containerOrNull() ?: return null
        val contexts = request.fillContexts
        val pkg = contexts.lastOrNull()?.structure?.activityComponent?.packageName ?: return null
        if (pkg.isEmpty() || pkg == packageName) return null

        var password = ""
        var username = ""
        var domain = ""
        var scheme = ""
        // Newest screen first. A two-step sign-in asks for the username on an earlier screen of the same session.
        for (context in contexts.asReversed()) {
            val parsed = StructureReader.read(context.structure, keepValues = true)
            val form = FieldDetector.detect(parsed.nodes) ?: continue
            if (password.isEmpty()) {
                if (!form.canSave) continue
                val typed = parsed.textOf(form.password)
                if (typed.isEmpty()) continue
                password = typed
                username = parsed.textOf(form.username)
                domain = form.webDomain
                scheme = form.webScheme
            } else if (username.isEmpty() && form.webDomain.equals(domain, ignoreCase = true)) {
                username = parsed.textOf(form.username)
            }
            if (password.isNotEmpty() && username.isNotEmpty()) break
        }
        if (password.isEmpty()) return null

        val token = AutofillPendingSaves.put(PendingSave(AutofillTarget(pkg, domain, scheme), username.trim(), password.toCharArray()))
        // If the save screen never opens, the typed password must not stay in memory for the life of the process.
        Handler(Looper.getMainLooper()).postDelayed({ AutofillPendingSaves.expire(token) }, AutofillPendingSaves.MAX_AGE_MS)

        // Its own task: the save screen must not become part of the other app's screen stack.
        val intent = Intent(this, AutofillSaveActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AutofillExtras.SAVE_TOKEN, token)
        return PendingIntent.getActivity(
            this, requestCodes.incrementAndGet(), intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
        ).intentSender
    }
}

/** The one row layout autofill shows inside other apps: AD ONE mark, a title and a line below it. */
internal object AutofillRows {
    fun row(packageName: String, title: String, subtitle: String): RemoteViews =
        RemoteViews(packageName, R.layout.autofill_item).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
        }
}
