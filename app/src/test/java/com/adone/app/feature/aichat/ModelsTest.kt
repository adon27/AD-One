package com.adone.app.feature.aichat

import com.adone.app.feature.aichat.domain.DeviceGate
import com.adone.app.feature.aichat.domain.DownloadEvent
import com.adone.app.feature.aichat.domain.DownloadMachine
import com.adone.app.feature.aichat.domain.DownloadRules
import com.adone.app.feature.aichat.domain.DownloadState
import com.adone.app.feature.aichat.domain.ModelCatalog
import com.adone.app.feature.aichat.domain.ModelRouting
import com.adone.app.feature.aichat.domain.ModelTier
import com.adone.app.feature.aichat.domain.WorkSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    private val gb = 1_000_000_000L

    @Test fun builtInCatalogueParses() {
        val all = ModelCatalog.ALL
        assertEquals(4, all.size)
        assertTrue(all.any { it.tier == ModelTier.MAIN })
        assertTrue(all.any { it.tier == ModelTier.MINI })
        for (e in all) {
            assertEquals(64, e.sha256.length)
            assertTrue(e.url, e.url.startsWith("https://huggingface.co/" + e.repo + "/resolve/main/"))
            assertTrue(DownloadRules.allowedUrl(e.url))
            assertTrue(e.localName.endsWith(".gguf"))
        }
        assertEquals(all.map { it.id }.toSet().size, all.size)
    }

    @Test fun catalogueRejectsBadEntries() {
        val text = """{"version":1,"models":[
          {"id":"ok","tier":"mini","name":"Ok","repo":"a/b","file":"m.gguf","bytes":100,"sha256":"${"A".repeat(64)}","minRam":1},
          {"id":"badtier","tier":"huge","repo":"a/b","file":"m.gguf","bytes":100},
          {"id":"traversal","tier":"mini","repo":"a/b","file":"../x.gguf","bytes":100},
          {"id":"notgguf","tier":"mini","repo":"a/b","file":"x.bin","bytes":100},
          {"id":"badrepo","tier":"mini","repo":"a/b/c","file":"x.gguf","bytes":100},
          {"id":"nosize","tier":"mini","repo":"a/b","file":"x.gguf","bytes":0},
          {"id":"badsha","tier":"mini","repo":"a/b","file":"y.gguf","bytes":5,"sha256":"xyz"},
          {"id":"ok","tier":"main","repo":"a/b","file":"dup.gguf","bytes":100}
        ]}"""
        val list = ModelCatalog.parse(text)
        assertEquals(listOf("ok", "badsha"), list.map { it.id })
        assertEquals("a".repeat(64), list[0].sha256)
        assertEquals("", list[1].sha256)
        assertEquals(emptyList<Any>(), ModelCatalog.parse("nonsense"))
        assertEquals(emptyList<Any>(), ModelCatalog.parse("""{"version":2,"models":[]}"""))
    }

    @Test fun ramGating() {
        val main = ModelCatalog.ALL.first { it.tier == ModelTier.MAIN }
        val mini = ModelCatalog.ALL.first { it.tier == ModelTier.MINI }
        val roomy = 100 * gb
        // A 6 GB phone: no Main, Mini yes.
        assertFalse(DeviceGate.check(main, 5_800_000_000L, roomy).offered)
        assertEquals("Needs a phone with at least 8 GB of RAM.", DeviceGate.check(main, 5_800_000_000L, roomy).reason)
        assertTrue(DeviceGate.check(mini, 5_800_000_000L, roomy).canDownload)
        // An "8 GB" phone reports about 7.4 GB: Main offered, with a warning.
        val eight = DeviceGate.check(main, 7_400_000_000L, roomy)
        assertTrue(eight.offered && eight.canDownload)
        assertNotNull(eight.warning)
        // A "12 GB" phone: no warning.
        assertNull(DeviceGate.check(main, 11_500_000_000L, roomy).warning)
        // Unknown RAM (0) does not block.
        assertTrue(DeviceGate.check(main, 0, roomy).offered)
    }

    @Test fun storageGating() {
        val main = ModelCatalog.ALL.first { it.tier == ModelTier.MAIN }
        val tight = DeviceGate.check(main, 12 * gb, main.bytes)
        assertTrue(tight.offered)
        assertFalse(tight.canDownload)
        assertNotNull(tight.reason)
        // Most of it already downloaded: only the rest plus the margin is needed.
        assertTrue(DeviceGate.check(main, 12 * gb, DeviceGate.STORAGE_MARGIN + 10, alreadyDownloadedBytes = main.bytes - 10).canDownload)
        // Unknown free space (-1) does not block.
        assertTrue(DeviceGate.check(main, 12 * gb, -1).canDownload)
    }

    @Test fun routing() {
        val all = ModelCatalog.ALL
        val main = all.filter { it.tier == ModelTier.MAIN }
        val mini = all.filter { it.tier == ModelTier.MINI }
        assertNull(ModelRouting.forChat(emptyList()))
        assertEquals(mini[0], ModelRouting.forChat(mini))
        assertEquals(main[0], ModelRouting.forChat(all))
        assertEquals(mini[1], ModelRouting.forChat(all, preferredId = mini[1].id))
        assertEquals(main[0], ModelRouting.forChat(main, preferredId = mini[1].id)) // preferred not downloaded
        // QUICK: Mini first; MAIN: Main first; each falls back to the other.
        assertEquals(mini[0], ModelRouting.forTask(quick = true, installed = all))
        assertEquals(main[0], ModelRouting.forTask(quick = false, installed = all))
        assertEquals(main[0], ModelRouting.forTask(quick = true, installed = main))
        assertEquals(mini[0], ModelRouting.forTask(quick = false, installed = mini))
        assertNull(ModelRouting.forTask(quick = true, installed = emptyList()))
    }

    @Test fun downloadStateMachine() {
        var s: DownloadState = DownloadState.NotDownloaded
        s = DownloadMachine.reduce(s, DownloadEvent.Start(1000, waitingForWifi = true))
        assertEquals(DownloadState.Queued(0, 1000, true), s)
        s = DownloadMachine.reduce(s, DownloadEvent.Progress(250, 1000))
        assertEquals(DownloadState.Running(250, 1000), s)
        assertEquals(0.25f, DownloadMachine.fraction(s)!!, 1e-6f)
        s = DownloadMachine.reduce(s, DownloadEvent.Pause)
        assertEquals(DownloadState.Paused(250, 1000), s)
        s = DownloadMachine.reduce(s, DownloadEvent.Progress(300, 1000)) // late progress while paused is ignored
        assertEquals(DownloadState.Paused(250, 1000), s)
        s = DownloadMachine.reduce(s, DownloadEvent.Resume(waitingForWifi = false))
        assertEquals(DownloadState.Queued(250, 1000, false), s)
        s = DownloadMachine.reduce(s, DownloadEvent.Progress(5000, 1000)) // clamped
        assertEquals(DownloadState.Running(1000, 1000), s)
        s = DownloadMachine.reduce(s, DownloadEvent.Downloaded)
        assertEquals(DownloadState.Verifying(1000), s)
        assertEquals(DownloadState.Ready, DownloadMachine.reduce(s, DownloadEvent.Verified))
        val bad = DownloadMachine.reduce(s, DownloadEvent.HashMismatch)
        assertEquals(DownloadState.Failed(0, 1000, DownloadMachine.HASH_MISMATCH), bad)
        assertEquals(DownloadState.Queued(0, 1000, false), DownloadMachine.reduce(bad, DownloadEvent.Resume(false)))
        assertEquals(DownloadState.NotDownloaded, DownloadMachine.reduce(DownloadState.Running(5, 10), DownloadEvent.Cancel))
        assertEquals(DownloadState.Failed(5, 10, "x"), DownloadMachine.reduce(DownloadState.Running(5, 10), DownloadEvent.Error("x")))
        // Nonsense events leave the state alone.
        assertEquals(DownloadState.Ready, DownloadMachine.reduce(DownloadState.Ready, DownloadEvent.Pause))
        assertEquals(DownloadState.Ready, DownloadMachine.reduce(DownloadState.Ready, DownloadEvent.Start(1, false)))
        assertEquals(DownloadState.NotDownloaded, DownloadMachine.reduce(DownloadState.Ready, DownloadEvent.Delete))
    }

    @Test fun deriveFromDiskAndJob() {
        assertEquals(DownloadState.Ready, DownloadMachine.derive(true, 0, 10, null))
        assertEquals(DownloadState.NotDownloaded, DownloadMachine.derive(false, 0, 10, null))
        assertEquals(DownloadState.Paused(4, 10), DownloadMachine.derive(false, 4, 10, null))
        assertEquals(DownloadState.Paused(4, 10), DownloadMachine.derive(false, 4, 10, WorkSnapshot(WorkSnapshot.Status.CANCELLED)))
        assertEquals(DownloadState.Running(6, 10), DownloadMachine.derive(false, 4, 10, WorkSnapshot(WorkSnapshot.Status.RUNNING, done = 6)))
        assertEquals(DownloadState.Verifying(10), DownloadMachine.derive(false, 10, 10, WorkSnapshot(WorkSnapshot.Status.RUNNING, verifying = true)))
        assertEquals(DownloadState.Queued(4, 10, true), DownloadMachine.derive(false, 4, 10, WorkSnapshot(WorkSnapshot.Status.ENQUEUED, waitingForWifi = true)))
        assertEquals(DownloadState.Failed(0, 10, "boom"), DownloadMachine.derive(false, 0, 10, WorkSnapshot(WorkSnapshot.Status.FAILED, message = "boom")))
        // Finished job but the file is gone (deleted): start over.
        assertEquals(DownloadState.NotDownloaded, DownloadMachine.derive(false, 0, 10, WorkSnapshot(WorkSnapshot.Status.SUCCEEDED)))
    }

    @Test fun downloadRules() {
        assertTrue(DownloadRules.allowedUrl("https://huggingface.co/a/b/resolve/main/x.gguf"))
        assertTrue(DownloadRules.allowedUrl("https://cdn-lfs-us-1.hf.co/repos/x"))
        assertTrue(DownloadRules.allowedUrl("https://cas-bridge.xethub.hf.co/xet-bridge-us/x"))
        assertFalse(DownloadRules.allowedUrl("http://huggingface.co/a"))
        assertFalse(DownloadRules.allowedUrl("https://huggingface.co.evil.com/a"))
        assertFalse(DownloadRules.allowedUrl("https://evilhf.co/a"))
        assertFalse(DownloadRules.allowedUrl("https://user@huggingface.co/a"))
        assertFalse(DownloadRules.allowedUrl("https://huggingface.co:8080/a"))
        assertFalse(DownloadRules.allowedUrl("not a url"))

        assertEquals(DownloadRules.Action.APPEND, DownloadRules.onResponse(206, 100, 1000))
        assertEquals(DownloadRules.Action.RESTART, DownloadRules.onResponse(200, 100, 1000))
        assertEquals(DownloadRules.Action.RESTART, DownloadRules.onResponse(200, 0, 1000))
        assertEquals(DownloadRules.Action.COMPLETE, DownloadRules.onResponse(416, 1000, 1000))
        assertEquals(DownloadRules.Action.FAIL, DownloadRules.onResponse(416, 10, 1000))
        assertEquals(DownloadRules.Action.FAIL, DownloadRules.onResponse(404, 0, 1000))
    }
}
