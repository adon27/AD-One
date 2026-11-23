package com.adone.app.feature.aichat.domain

import java.net.URI

/**
 * Online providers that host Apertus behind an OpenAI-compatible Chat Completions API.
 *
 * Every base URL and model id below was read from the provider's own public documentation (see [docsUrl]);
 * where a value could not be confirmed it is left empty or marked with a placeholder for the user to fill in.
 * The user can edit both fields for every preset.
 */
data class ProviderPreset(
    val id: String,
    val name: String,
    /** Base URL ending before `/chat/completions`. May contain a `{placeholder}` the user must replace. */
    val baseUrl: String,
    /** Documented model ids, first is the default. Empty when none could be confirmed. */
    val models: List<String>,
    val docsUrl: String,
    /** True when the docs describe `GET {base}/models`. */
    val listsModels: Boolean,
    /** Documented thinking variant: the model id plus this suffix. Null when thinking is not documented. */
    val thinkingSuffix: String? = null,
    val note: String = "",
)

object Providers {
    const val CUSTOM = "custom"

    val ALL: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = "publicai", name = "Public AI",
            baseUrl = "https://api.publicai.co/v1",
            models = listOf("swiss-ai/apertus-v1.5-8b", "swiss-ai/apertus-v1.5-70b"),
            docsUrl = "https://platform.publicai.co/api",
            listsModels = true, thinkingSuffix = "-thinking",
            note = "Model ids are lower case. Thinking uses the \"-thinking\" model variant.",
        ),
        ProviderPreset(
            id = "infomaniak", name = "Infomaniak",
            baseUrl = "https://api.infomaniak.com/1/ai/{product_id}/openai",
            models = emptyList(),
            docsUrl = "https://developer.infomaniak.com/docs/api",
            listsModels = false,
            note = "Replace {product_id} with the id of your AI Tools product, and enter the Apertus model id shown in your Infomaniak console.",
        ),
        ProviderPreset(
            id = "swisscom", name = "Swisscom",
            baseUrl = "https://api.swisscom.com/products/swiss-ai-platform/apertus-1.5-70b/v1",
            models = listOf("swiss-ai/Apertus-v1.5-70B"),
            docsUrl = "https://docs.cloud.swisscom.ch/guide/cloud-services/aip/models/apertus-1_5_70B",
            listsModels = false,
            note = "Swisscom documents that thinking mode is not supported.",
        ),
        ProviderPreset(
            id = "featherless", name = "Featherless",
            baseUrl = "https://api.featherless.ai/v1",
            models = listOf("swiss-ai/Apertus-v1.5-70B"),
            docsUrl = "https://apertus-ai.org/docs/deploy/featherless/",
            listsModels = false,
        ),
        ProviderPreset(
            id = CUSTOM, name = "Custom",
            baseUrl = "", models = emptyList(), docsUrl = "", listsModels = true,
            note = "Any server with an OpenAI-compatible /chat/completions endpoint.",
        ),
    )

    fun byId(id: String?): ProviderPreset = ALL.firstOrNull { it.id == id } ?: ALL.first()
}

/** Result of checking a base URL typed by the user. */
sealed interface BaseUrlCheck {
    /** [url] is normalised: trimmed, no trailing slash. */
    data class Ok(val url: String) : BaseUrlCheck
    data class Bad(val message: String) : BaseUrlCheck
}

object BaseUrls {
    const val MAX_LENGTH = 300
    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")

    /**
     * HTTPS only. Plain http is accepted only for this phone itself (localhost) and only when [allowLocalHttp]
     * (debug builds). No user name or password in the address, no query or fragment, no placeholders left.
     */
    fun check(raw: String, allowLocalHttp: Boolean): BaseUrlCheck {
        val text = raw.trim().trimEnd('/')
        if (text.isEmpty()) return BaseUrlCheck.Bad("Enter the base URL")
        if (text.length > MAX_LENGTH) return BaseUrlCheck.Bad("The address is too long")
        if (text.contains('{') || text.contains('}')) return BaseUrlCheck.Bad("Replace the part in {braces} with your own value")
        if (text.any { it.isWhitespace() || it.isISOControl() }) return BaseUrlCheck.Bad("The address must not contain spaces")
        val uri = try { URI(text) } catch (e: Exception) { return BaseUrlCheck.Bad("This is not a valid address") }
        val scheme = uri.scheme?.lowercase() ?: return BaseUrlCheck.Bad("Start the address with https://")
        val host = uri.host?.lowercase()
        if (host.isNullOrEmpty()) return BaseUrlCheck.Bad("This is not a valid address")
        if (uri.rawUserInfo != null) return BaseUrlCheck.Bad("Do not put a user name or password in the address")
        if (uri.rawQuery != null || uri.rawFragment != null) return BaseUrlCheck.Bad("Remove the part after ? or #")
        return when (scheme) {
            "https" -> BaseUrlCheck.Ok(text)
            "http" -> if (allowLocalHttp && host in LOCAL_HOSTS) BaseUrlCheck.Ok(text)
            else BaseUrlCheck.Bad("Only https:// addresses are allowed")
            else -> BaseUrlCheck.Bad("Only https:// addresses are allowed")
        }
    }

    fun chatUrl(base: String) = "$base/chat/completions"
    fun modelsUrl(base: String) = "$base/models"
}
