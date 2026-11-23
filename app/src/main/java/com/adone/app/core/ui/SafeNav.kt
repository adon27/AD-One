package com.adone.app.core.ui

import androidx.navigation.NavHostController

/**
 * Opens [route] if such a screen exists. Routes that arrive as data (a search result, a line of the
 * briefing, something a tool registered with the hub) may name a screen this build does not have;
 * that must leave the user where they are, not close the app. Returns false when nothing was opened.
 */
fun NavHostController.openRoute(route: String?): Boolean {
    val target = route?.trim().orEmpty()
    if (target.isEmpty() || target.length > 300) return false
    return try {
        navigate(target) { launchSingleTop = true }
        true
    } catch (e: IllegalArgumentException) { // no destination matches the route
        false
    } catch (e: IllegalStateException) { // the navigation graph is not ready
        false
    }
}
