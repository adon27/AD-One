package com.adone.app.feature.webadmin

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubItem
import com.adone.app.core.hub.HubSource
import com.adone.app.feature.webadmin.data.WebStore

/**
 * Domain and certificate expiry dates the website monitor has already stored, for "Expiring soon" and the
 * briefing. Reads the stored state only: no network, and nothing when a date has not been read yet.
 */
object WebAdminHub : HubSource {
    override val name: String = WEBADMIN_ROUTE

    override suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> {
        val store = WebStore.get(c.appContext)
        val out = ArrayList<HubItem>()
        for (site in store.sites()) {
            val state = store.data(site.id).state
            val route = "$WEBADMIN_ROUTE/site/${site.id}"
            if (site.watch.domain && state.domainExpiry > 0 && state.domainExpiry >= fromMillis && state.domainExpiry < toMillis) {
                out += HubItem(
                    source = name, id = "${site.id}:domain", title = "${site.name}: domain",
                    detail = if (state.domainRegistrar.isBlank()) "Domain registration" else "Domain registration · ${state.domainRegistrar.take(60)}",
                    dueAt = state.domainExpiry, route = route, kind = HubItem.EXPIRY,
                )
            }
            if (site.watch.ssl && state.sslNotAfter > 0 && state.sslNotAfter >= fromMillis && state.sslNotAfter < toMillis) {
                out += HubItem(
                    source = name, id = "${site.id}:ssl", title = "${site.name}: SSL certificate",
                    detail = if (state.sslIssuer.isBlank()) "SSL certificate" else "SSL certificate · ${state.sslIssuer.take(60)}",
                    dueAt = state.sslNotAfter, route = route, kind = HubItem.EXPIRY,
                )
            }
        }
        return out
    }
}
