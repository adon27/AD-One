package com.adone.app.feature.webadmin.domain

/** The add / edit form of a site as typed, and its validation. */
data class SiteForm(
    val name: String = "",
    val url: String = "",
    val intervalMin: Int = 60,
    val watch: Watch = Watch(),
    val slowMs: String = "3000",
    /** Blank means "any 2xx or 3xx". */
    val expectedStatus: String = "200",
    val keyword: String = "",
    val alerts: Boolean = true,
    val changeStart: String = "",
    val changeStop: String = "",
    val dkimSelectors: String = "",
    val expectedPorts: String = "",
) {
    data class Errors(val name: String? = null, val url: String? = null, val slowMs: String? = null, val expectedStatus: String? = null) {
        val any: Boolean get() = name != null || url != null || slowMs != null || expectedStatus != null
    }

    fun validate(): Errors {
        val n = name.trim()
        val status = expectedStatus.trim()
        val slow = slowMs.trim().toIntOrNull()
        return Errors(
            name = when { n.isEmpty() -> "Give the site a name"; n.length > 80 -> "Use at most 80 characters"; else -> null },
            url = if (WebUrls.normalise(url) == null) "Enter a web address such as example.com or https://example.com/page" else null,
            slowMs = if (slow == null || slow !in 100..60_000) "Enter milliseconds from 100 to 60000" else null,
            expectedStatus = if (status.isEmpty() || (status.toIntOrNull()?.let { it in 100..599 } == true)) null else "Enter an HTTP status such as 200, or leave blank for any 2xx/3xx",
        )
    }

    /** The site this form describes. Call only when [validate] found nothing. [existing] keeps id and creation time on edit. */
    fun toSite(existing: Site?, newId: String, now: Long): Site = Site(
        id = existing?.id ?: newId,
        name = name.trim().take(80),
        url = WebUrls.normalise(url) ?: url.trim(),
        intervalMin = if (intervalMin in Site.INTERVALS) intervalMin else 60,
        watch = watch,
        slowMs = slowMs.trim().toIntOrNull()?.coerceIn(100, 60_000) ?: 3000,
        expectedStatus = expectedStatus.trim().toIntOrNull() ?: 0,
        keyword = keyword.trim().take(200),
        alerts = alerts,
        expectedPorts = Ports.parseBaseline(expectedPorts),
        changeStart = changeStart.trim().take(200),
        changeStop = changeStop.trim().take(200),
        dkimSelectors = dkimSelectors.trim().take(300),
        createdAt = existing?.createdAt ?: now,
    )

    companion object {
        fun of(site: Site): SiteForm = SiteForm(
            site.name, site.url, site.intervalMin, site.watch, site.slowMs.toString(), if (site.expectedStatus == 0) "" else site.expectedStatus.toString(),
            site.keyword, site.alerts, site.changeStart, site.changeStop, site.dkimSelectors, site.expectedPorts.joinToString(", "),
        )
    }
}
