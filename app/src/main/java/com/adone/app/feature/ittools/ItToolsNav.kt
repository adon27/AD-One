package com.adone.app.feature.ittools

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.ittools.ui.Base64Screen
import com.adone.app.feature.ittools.ui.DnsScreen
import com.adone.app.feature.ittools.ui.HashScreen
import com.adone.app.feature.ittools.ui.IpScreen
import com.adone.app.feature.ittools.ui.ItHubScreen
import com.adone.app.feature.ittools.ui.JsonScreen
import com.adone.app.feature.ittools.ui.JwtScreen
import com.adone.app.feature.ittools.ui.LogScreen
import com.adone.app.feature.ittools.ui.PasswordScreen
import com.adone.app.feature.ittools.ui.QrScreen
import com.adone.app.feature.ittools.ui.RegexScreen
import com.adone.app.feature.ittools.ui.RemoteScreen
import com.adone.app.feature.ittools.ui.SshScreen
import com.adone.app.feature.ittools.ui.TimeScreen

/** Root route of the IT Toolbox. Every tool is a sub-route "ittools/<tool>". */
const val IT_TOOLS_ROUTE = "ittools"

/** Entry point of the IT Toolbox. Registers the hub and one route per tool. */
fun NavGraphBuilder.itToolsGraph(nav: NavHostController) {
    val back: () -> Unit = { nav.popBackStack() }
    composable(IT_TOOLS_ROUTE) { ItHubScreen(onBack = back, onOpen = { route -> nav.navigate(route) { launchSingleTop = true } }) }
    composable("$IT_TOOLS_ROUTE/ip") { IpScreen(back) }
    composable("$IT_TOOLS_ROUTE/dns") { DnsScreen(back) }
    composable("$IT_TOOLS_ROUTE/hash") { HashScreen(back) }
    composable("$IT_TOOLS_ROUTE/password") { PasswordScreen(back) }
    composable("$IT_TOOLS_ROUTE/qr") { QrScreen(back) }
    composable("$IT_TOOLS_ROUTE/json") { JsonScreen(back) }
    composable("$IT_TOOLS_ROUTE/base64") { Base64Screen(back) }
    composable("$IT_TOOLS_ROUTE/jwt") { JwtScreen(back) }
    composable("$IT_TOOLS_ROUTE/regex") { RegexScreen(back) }
    composable("$IT_TOOLS_ROUTE/log") { LogScreen(back) }
    composable("$IT_TOOLS_ROUTE/time") { TimeScreen(back) }
    composable("$IT_TOOLS_ROUTE/ssh") { SshScreen(back) }
    composable("$IT_TOOLS_ROUTE/remote") { RemoteScreen(back) }
}
