package com.adone.app.feature.vault.autofill

import android.content.Context
import android.content.pm.PackageManager

/**
 * Remembers which vault logins the user chose for which app. A small private preferences file
 * ([AutofillLinks.PREFS_NAME]) instead of a database table: hashed app key → vault item ids. See [AutofillLinks].
 */
class AutofillLinkStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(AutofillLinks.PREFS_NAME, Context.MODE_PRIVATE)

    /** Item ids linked to the app, most recently used first. Empty when the app cannot be identified. */
    fun linked(packageName: String, certSha256: String?): List<String> {
        val key = AutofillLinks.key(packageName, certSha256 ?: return emptyList()) ?: return emptyList()
        return AutofillLinks.decode(prefs.getString(key, null))
    }

    /** Returns false when the app cannot be identified (no signature visible), in which case nothing is stored. */
    fun link(packageName: String, certSha256: String?, itemId: String): Boolean {
        val key = AutofillLinks.key(packageName, certSha256 ?: return false) ?: return false
        val next = AutofillLinks.add(AutofillLinks.decode(prefs.getString(key, null)), itemId)
        prefs.edit().putString(key, AutofillLinks.encode(next)).apply()
        return true
    }

    /** Drops links to items that no longer exist. Call only with the complete list of current item ids. */
    fun prune(packageName: String, certSha256: String?, existingIds: Set<String>) {
        val key = AutofillLinks.key(packageName, certSha256 ?: return) ?: return
        val current = AutofillLinks.decode(prefs.getString(key, null))
        val kept = current.filter { it in existingIds }
        if (kept.size == current.size) return
        if (kept.isEmpty()) prefs.edit().remove(key).apply() else prefs.edit().putString(key, AutofillLinks.encode(kept)).apply()
    }

    companion object {
        /** Removes every link. For "Erase all data" and a vault reset. */
        fun clear(context: Context) {
            context.applicationContext.getSharedPreferences(AutofillLinks.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}

/**
 * What AD ONE can establish about the app being filled. [label] is chosen by that app and proves nothing, so the
 * package name is always shown next to it. [certSha256] is null when Android does not let AD ONE see the app
 * (it has no launcher icon); such an app can be filled after confirmation but never remembered.
 */
class AppIdentity(val packageName: String, val label: String, val certSha256: String?) {
    /** "Label (package)", or just the package when the app has no readable name. */
    val display: String get() = if (label.isEmpty() || label == packageName) packageName else "$label ($packageName)"

    companion object {
        fun of(context: Context, packageName: String): AppIdentity {
            val pm = context.packageManager
            val label = try {
                pm.getApplicationLabel(pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))).toString().trim().take(60)
            } catch (t: Throwable) {
                ""
            }
            val cert = try {
                val info = pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
                val signers = info.signingInfo?.apkContentsSigners
                if (signers == null || signers.isEmpty()) null else AutofillLinks.certFingerprint(signers.map { it.toByteArray() })
            } catch (t: Throwable) {
                null
            }
            return AppIdentity(packageName, label, cert)
        }
    }
}
