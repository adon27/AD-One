package com.adone.app.feature.webadmin.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.adone.app.feature.webadmin.domain.ChangeDetect
import com.adone.app.feature.webadmin.domain.PixelDiff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Screenshot files: PNGs under `files/webadmin/shots/`, the newest [KEEP] per page and width. */
object Shots {
    /** A viewport to capture. Sizes are in CSS pixels; the picture is stored at exactly this size. */
    class Profile(val key: String, val label: String, val width: Int, val height: Int, val userAgent: String)

    val PHONE = Profile("phone", "Phone · 412 px", 412, 915, "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36")
    val DESKTOP = Profile("desktop", "Desktop · 1280 px", 1280, 800, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36")
    val PROFILES = listOf(PHONE, DESKTOP)
    const val KEEP = 3

    /** File-name key of a page: the site's id, or a hash of the address for an ad-hoc page. Letters, digits and "-" only. */
    fun keyFor(siteId: String?, url: String): String = (siteId ?: ("u" + ChangeDetect.sha256(url).take(24))).filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "x" }

    private fun prefix(key: String, profile: Profile) = "${key}_${profile.key}_"

    /** Stored pictures of one page and width, oldest first. */
    fun files(dir: File, key: String, profile: Profile): List<File> =
        dir.listFiles()?.filter { it.isFile && it.name.startsWith(prefix(key, profile)) && it.name.endsWith(".png") }?.sortedBy { it.name }.orEmpty()

    suspend fun save(dir: File, key: String, profile: Profile, bitmap: Bitmap, now: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            dir.mkdirs()
            // Zero-padded time, so sorting by name is sorting by age.
            val target = File(dir, prefix(key, profile) + String.format(java.util.Locale.US, "%015d", now) + ".png")
            val tmp = File(dir, target.name + ".tmp")
            FileOutputStream(tmp).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); out.flush(); out.fd.sync() }
            if (!tmp.renameTo(target)) { tmp.delete(); false } else {
                files(dir, key, profile).dropLast(KEEP).forEach { it.delete() }
                true
            }
        } catch (e: Exception) {
            false
        } catch (e: OutOfMemoryError) {
            false
        }
    }

    class Comparison(val before: Bitmap, val after: Bitmap, val highlight: Bitmap, val percent: Double, val beforeAt: Long, val afterAt: Long)

    fun timeOf(file: File): Long = file.name.substringAfterLast('_').substringBefore('.').toLongOrNull() ?: file.lastModified()

    suspend fun load(file: File): Bitmap? = withContext(Dispatchers.IO) {
        try { BitmapFactory.decodeFile(file.path) } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
    }

    /** Compares the two newest pictures. Null when there are fewer than two or they cannot be read. */
    suspend fun compareLatest(dir: File, key: String, profile: Profile): Comparison? = withContext(Dispatchers.Default) {
        val all = files(dir, key, profile)
        if (all.size < 2) null else try {
            val afterFile = all[all.size - 1]; val beforeFile = all[all.size - 2]
            val after = BitmapFactory.decodeFile(afterFile.path)
            var before = BitmapFactory.decodeFile(beforeFile.path)
            if (after == null || before == null) null else {
                // Pictures are stored at the profile's size; an older file of another size is scaled so the two can be laid over each other.
                if (before.width != after.width || before.height != after.height) before = Bitmap.createScaledBitmap(before, after.width, after.height, true)
                val w = after.width; val h = after.height
                val a = IntArray(w * h); val b = IntArray(w * h)
                before.getPixels(a, 0, w, 0, 0, w, h)
                after.getPixels(b, 0, w, 0, 0, w, h)
                val diff = PixelDiff.compare(a, b)
                Comparison(before, after, Bitmap.createBitmap(diff.highlight, w, h, Bitmap.Config.ARGB_8888), diff.percent, timeOf(beforeFile), timeOf(afterFile))
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }
}
