package com.adone.app.feature.aichat.data

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import com.adone.app.feature.aichat.domain.ModelCatalog
import com.adone.app.feature.aichat.domain.ModelEntry
import java.io.File

/**
 * Where downloaded models live: `files/aichat_models/` in the app's private internal storage (no other app can
 * read it, it is removed with the app). A model being downloaded is `<id>.gguf.part`; it is renamed to
 * `<id>.gguf` only after its SHA-256 matched. The folder is not in backups (core/backup/ToolData does not
 * list it, and Android backup is off) and "Erase all data" must delete it.
 */
object ModelFiles {
    const val FOLDER = "aichat_models"

    fun dir(context: Context): File = File(context.applicationContext.filesDir, FOLDER)

    fun file(context: Context, e: ModelEntry): File = File(dir(context), e.localName)

    fun partFile(context: Context, e: ModelEntry): File = File(dir(context), e.localName + ".part")

    /** A model counts as downloaded when its final file exists with the published size. */
    fun isInstalled(context: Context, e: ModelEntry): Boolean = file(context, e).let { it.isFile && it.length() == e.bytes }

    fun installed(context: Context): List<ModelEntry> = ModelCatalog.ALL.filter { isInstalled(context, it) }

    fun partialBytes(context: Context, e: ModelEntry): Long = partFile(context, e).let { if (it.isFile) it.length() else 0L }

    fun delete(context: Context, e: ModelEntry) {
        runCatching { file(context, e).delete() }
        runCatching { partFile(context, e).delete() }
    }

    /** Free bytes where models are stored; -1 when unknown. */
    fun freeBytes(context: Context): Long = try {
        val d = dir(context).apply { mkdirs() }
        StatFs(d.path).availableBytes
    } catch (t: Throwable) {
        -1
    }

    /** Total RAM as Android reports it; 0 when unknown. */
    fun totalRam(context: Context): Long = try {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        info.totalMem
    } catch (t: Throwable) {
        0
    }
}
