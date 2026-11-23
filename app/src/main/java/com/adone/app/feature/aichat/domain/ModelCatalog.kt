package com.adone.app.feature.aichat.domain

import com.adone.app.core.util.JsonSafe

/** The two sizes the app offers. */
enum class ModelTier(val key: String, val label: String) {
    /** The 8B model: offline chat and heavier tasks. Needs an 8 GB phone. */
    MAIN("main", "Main"),

    /** A small Apertus for quick features. Runs on any supported phone. */
    MINI("mini", "Mini");

    companion object {
        fun of(s: String?): ModelTier? = entries.firstOrNull { it.key == s }
    }
}

/** One downloadable GGUF file. */
data class ModelEntry(
    val id: String,
    val tier: ModelTier,
    val name: String,
    /** Hugging Face repository, "owner/name". */
    val repo: String,
    /** File path inside the repository. */
    val file: String,
    val bytes: Long,
    /** Lower-case hex SHA-256 from the repository's LFS metadata, or "" when not published. */
    val sha256: String,
    /** Total device RAM below which the model is not offered. */
    val minRamBytes: Long,
    /** Below this the model works but the phone may close other apps; a warning is shown. */
    val comfortRamBytes: Long,
    val contextLength: Int,
    val license: String,
    val note: String,
) {
    val url: String get() = "https://huggingface.co/$repo/resolve/main/$file"
    val pageUrl: String get() = "https://huggingface.co/$repo"
    /** Name of the file on the phone (always a plain name). */
    val localName: String get() = "$id.gguf"
}

/**
 * The models the app can download. Kept as JSON (parsed and validated like any input) so it can later be
 * moved to an asset or fetched without touching the code. Sizes and SHA-256 values were read from the
 * Hugging Face API (`/api/models/<repo>/tree/main`, field `lfs.oid`).
 *
 * RAM thresholds: Android reports total RAM somewhat below the marketed size (an "8 GB" phone shows about
 * 7.2 to 7.7 GB), so the thresholds are set just under the marketed class.
 */
object ModelCatalog {
    private const val GB = 1_000_000_000L
    const val MAIN_MIN_RAM = 7_000_000_000L   // "8 GB" phones
    const val MAIN_COMFORT_RAM = 11_000_000_000L // "12 GB" phones
    const val MINI_MIN_RAM = 3_000_000_000L

    val JSON: String = """
    {"version":1,"models":[
     {"id":"apertus-v15-8b-q4km","tier":"main","name":"Apertus 1.5 8B (Q4_K_M, text)",
      "repo":"Colby/apertus-v1.5-8b-text-Q4_K_M-GGUF","file":"apertus-v1.5-8b-text-q4_k_m.gguf",
      "bytes":5059027136,"sha256":"a037df8d87ff6caacee794ee85f55342f2152e0d359b7389033300c3bee5f299",
      "minRam":$MAIN_MIN_RAM,"comfortRam":$MAIN_COMFORT_RAM,"ctx":8192,"license":"Apache-2.0",
      "note":"Community text-only conversion of Apertus v1.5 8B."},
     {"id":"apertus-8b-2509-q4km","tier":"main","name":"Apertus 8B Instruct 2509 (Q4_K_M)",
      "repo":"unsloth/Apertus-8B-Instruct-2509-GGUF","file":"Apertus-8B-Instruct-2509-Q4_K_M.gguf",
      "bytes":5057885440,"sha256":"87e7f0eb5a1d33e1a8ea4e7fdd2363764e0465061dd92962e0073aec31a7944d",
      "minRam":$MAIN_MIN_RAM,"comfortRam":$MAIN_COMFORT_RAM,"ctx":8192,"license":"Apache-2.0",
      "note":"The first Apertus release. Use it if the 1.5 model does not load."},
     {"id":"apertus-v11-15b-q4km","tier":"mini","name":"Apertus Mini 1.5B (Q4_K_M)",
      "repo":"mradermacher/Apertus-v1.1-1.5B-Instruct-GGUF","file":"Apertus-v1.1-1.5B-Instruct.Q4_K_M.gguf",
      "bytes":980773984,"sha256":"45adddbb065e6c6dd6f8e9153ba3b0fa3a376699117b60e064a08cfb8bd940de",
      "minRam":$MINI_MIN_RAM,"comfortRam":${4 * GB},"ctx":4096,"license":"Apache-2.0",
      "note":"Small and fast. The model behind the swiss-ai Apertus Mini demo, as GGUF."},
     {"id":"apertus-v11-4b-q4km","tier":"mini","name":"Apertus Mini 4B (Q4_K_M)",
      "repo":"jondale/Apertus-v1.1-4B-Instruct-GGUF","file":"apertus-v1.1-4b-instruct-q4_k_m.gguf",
      "bytes":2429438816,"sha256":"3e016f161bf69e911870ca5634765987baf519db9a79ca2134d9797eee0fb057",
      "minRam":5000000000,"comfortRam":${7 * GB},"ctx":4096,"license":"Apache-2.0",
      "note":"Better answers than 1.5B, slower. Use one Mini model at a time."}
    ]}
    """.trimIndent()

    val ALL: List<ModelEntry> by lazy { parse(JSON) }

    fun byId(id: String?): ModelEntry? = ALL.firstOrNull { it.id == id }

    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private val REPO = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,95}/[A-Za-z0-9][A-Za-z0-9._-]{0,95}$")
    private val FILE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,150}\\.gguf$")

    /** Entries that fail validation are left out; a broken document gives an empty list. Never throws. */
    fun parse(text: String): List<ModelEntry> {
        val root = JsonSafe.obj(text) ?: return emptyList()
        if (root.optInt("version", -1) != 1) return emptyList()
        val arr = root.optJSONArray("models") ?: return emptyList()
        val out = ArrayList<ModelEntry>()
        for (i in 0 until minOf(arr.length(), 50)) {
            val o = arr.optJSONObject(i) ?: continue
            val id = JsonSafe.id(o.optString("id")) ?: continue
            val tier = ModelTier.of(o.optString("tier")) ?: continue
            val repo = o.optString("repo").takeIf { REPO.matches(it) && !it.contains("..") } ?: continue
            val file = o.optString("file").takeIf { FILE.matches(it) && !it.contains("..") } ?: continue
            val bytes = o.optLong("bytes", 0).takeIf { it in 1..100L * GB } ?: continue
            val sha = o.optString("sha256").lowercase().let { if (HEX64.matches(it)) it else "" }
            val minRam = o.optLong("minRam", 0).coerceAtLeast(0)
            if (out.any { it.id == id }) continue
            out += ModelEntry(
                id = id, tier = tier,
                name = JsonSafe.line(o, "name", 80).ifEmpty { id },
                repo = repo, file = file, bytes = bytes, sha256 = sha,
                minRamBytes = minRam,
                comfortRamBytes = o.optLong("comfortRam", minRam).coerceAtLeast(minRam),
                contextLength = o.optInt("ctx", 4096).coerceIn(512, 32768),
                license = JsonSafe.line(o, "license", 40),
                note = JsonSafe.line(o, "note", 200),
            )
        }
        return out
    }
}

/** Whether a model may be offered on this phone, and what to tell the user. */
data class Gate(val offered: Boolean, val canDownload: Boolean, val warning: String?, val reason: String?)

object DeviceGate {
    /** Room kept free besides the model file, so the phone does not run out of space. */
    const val STORAGE_MARGIN = 500_000_000L

    fun check(entry: ModelEntry, totalRamBytes: Long, freeBytes: Long, alreadyDownloadedBytes: Long = 0): Gate {
        if (totalRamBytes in 1 until entry.minRamBytes) {
            // Thresholds sit just under the marketed size, so 7.0 GB reported means an "8 GB" phone.
            val marketed = entry.minRamBytes / 1_000_000_000L + 1
            return Gate(false, false, null, "Needs a phone with at least $marketed GB of RAM.")
        }
        val warning = if (totalRamBytes in 1 until entry.comfortRamBytes) {
            "This phone has ${"%.1f".format(gb(totalRamBytes))} GB of RAM. The model will run, but Android may close other apps while it answers."
        } else null
        val remaining = (entry.bytes - alreadyDownloadedBytes).coerceAtLeast(0)
        if (freeBytes >= 0 && freeBytes < remaining + STORAGE_MARGIN) {
            return Gate(true, false, warning, "Needs ${"%.1f".format(gb(remaining + STORAGE_MARGIN))} GB of free storage; ${"%.1f".format(gb(freeBytes))} GB is free.")
        }
        return Gate(true, true, warning, null)
    }

    private fun gb(b: Long) = b / 1_000_000_000.0
}

/** Which downloaded model answers. */
object ModelRouting {
    /** First downloaded model of the tier, in catalogue order. */
    fun pick(tier: ModelTier, installed: List<ModelEntry>): ModelEntry? = installed.firstOrNull { it.tier == tier }

    /** Chat: Main when downloaded, else Mini. A model the user chose explicitly wins when it is downloaded. */
    fun forChat(installed: List<ModelEntry>, preferredId: String? = null): ModelEntry? =
        installed.firstOrNull { it.id == preferredId } ?: pick(ModelTier.MAIN, installed) ?: pick(ModelTier.MINI, installed)

    /** QUICK uses Mini if present, else Main; MAIN uses Main, else Mini. */
    fun forTask(quick: Boolean, installed: List<ModelEntry>): ModelEntry? =
        if (quick) pick(ModelTier.MINI, installed) ?: pick(ModelTier.MAIN, installed)
        else pick(ModelTier.MAIN, installed) ?: pick(ModelTier.MINI, installed)
}
