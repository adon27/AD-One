package com.adone.app.feature.receipts

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.adone.app.core.ui.Routes
import com.adone.app.feature.receipts.ui.ReceiptCaptureScreen
import com.adone.app.feature.receipts.ui.ReceiptEditScreen
import com.adone.app.feature.receipts.ui.ReceiptViewScreen
import com.adone.app.feature.receipts.ui.ReceiptsScreen

private const val ARG_ID = "id"
private const val ARG_SRC = "src"
private const val CAPTURE = "${Routes.RECEIPTS}/capture"
private const val EDIT = "${Routes.RECEIPTS}/edit"
private const val VIEW = "${Routes.RECEIPTS}/view"

/** File names and ids are UUID-like; anything else is dropped rather than put into a route. */
private fun safe(value: String): String = if (Regex("""[A-Za-z0-9._-]{1,80}""").matches(value)) value else ""

private fun editRoute(id: String = "", src: String = "") = "$EDIT?$ARG_ID=${safe(id)}&$ARG_SRC=${safe(src)}"

/** Entry point of the Receipts tool. Registers every route that starts with "receipts". */
fun NavGraphBuilder.receiptsGraph(nav: NavHostController) {
    composable(Routes.RECEIPTS) {
        ReceiptsScreen(
            onBack = { nav.popBackStack() },
            onCapture = { nav.navigate(CAPTURE) },
            onReview = { src -> nav.navigate(editRoute(src = src)) },
            onOpen = { id -> nav.navigate("$VIEW/${safe(id)}") },
            onEdit = { id -> nav.navigate(editRoute(id = id)) },
        )
    }
    composable(CAPTURE) {
        ReceiptCaptureScreen(
            onBack = { nav.popBackStack() },
            onCaptured = { src -> nav.navigate(editRoute(src = src)) { popUpTo(Routes.RECEIPTS) } },
            onManual = { nav.navigate(editRoute()) { popUpTo(Routes.RECEIPTS) } },
        )
    }
    composable(
        "$EDIT?$ARG_ID={$ARG_ID}&$ARG_SRC={$ARG_SRC}",
        arguments = listOf(
            navArgument(ARG_ID) { type = NavType.StringType; defaultValue = "" },
            navArgument(ARG_SRC) { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        ReceiptEditScreen(
            receiptId = entry.arguments?.getString(ARG_ID).orEmpty(),
            tempName = entry.arguments?.getString(ARG_SRC).orEmpty(),
            onBack = { nav.popBackStack() },
            onSaved = { id, wasNew ->
                if (wasNew) nav.navigate("$VIEW/${safe(id)}") { popUpTo(Routes.RECEIPTS) } else nav.popBackStack()
            },
        )
    }
    composable("$VIEW/{$ARG_ID}") { entry ->
        ReceiptViewScreen(
            receiptId = entry.arguments?.getString(ARG_ID).orEmpty(),
            onBack = { nav.popBackStack() },
            onEdit = { id -> nav.navigate(editRoute(id = id)) },
        )
    }
}
