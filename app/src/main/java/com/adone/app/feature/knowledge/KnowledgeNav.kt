package com.adone.app.feature.knowledge

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.adone.app.core.ui.Routes
import com.adone.app.feature.knowledge.ui.KnowledgeScreen
import com.adone.app.feature.knowledge.ui.NoteEditorScreen

/** Argument value of the editor route for a note that does not exist yet. */
private const val NEW_NOTE = "new"

/** Entry point of the Knowledge module. Registers every route that starts with "knowledge". */
fun NavGraphBuilder.knowledgeGraph(nav: NavHostController) {
    composable(Routes.KNOWLEDGE) {
        KnowledgeScreen(
            onBack = { nav.popBackStack() },
            onOpenNote = { id -> nav.navigate("${Routes.KNOWLEDGE}/note/${id ?: NEW_NOTE}") { launchSingleTop = true } },
        )
    }
    // Full-screen, distraction-free note editor.
    composable("${Routes.KNOWLEDGE}/note/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        val id = entry.arguments?.getString("id")?.takeIf { it != NEW_NOTE }
        NoteEditorScreen(noteId = id, onBack = { nav.popBackStack() })
    }
}
