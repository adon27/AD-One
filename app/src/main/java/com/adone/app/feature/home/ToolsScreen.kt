package com.adone.app.feature.home

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TOOLS

/** The Tools tab: every utility, grouped by what it is for. */
@Composable
fun ToolsScreen(nav: NavHostController) {
    val pinContext = androidx.compose.ui.platform.LocalContext.current
    val groups = TOOLS.groupBy { it.group }
    ScreenScaffold(title = "Tools") { padding ->
        LazyColumn(
            Modifier.fillMaxSize().testTag("tools"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { (group, tools) ->
                item(key = "header_$group") { SectionHeader(group) }
                items(tools, key = { it.route }) { tool ->
                    AdCard(onClick = { nav.navigate(tool.route) { launchSingleTop = true } }, onLongClick = { com.adone.app.core.shortcuts.Shortcuts.pin(pinContext, tool.route) }, onLongClickLabel = "Add to home screen", modifier = Modifier.testTag("tool_${tool.route}")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Box(
                                Modifier.size(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(AdColors.Blue.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(tool.icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(24.dp)) }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tool.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(tool.tagline, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
