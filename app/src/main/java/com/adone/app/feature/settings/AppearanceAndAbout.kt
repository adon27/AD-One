package com.adone.app.feature.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.BuildConfig
import com.adone.app.core.ui.Accent
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AuroraBox
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ThemeMode
import com.adone.app.core.ui.cycle
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.pulse

const val ABOUT_ROUTE = "about"

/** The name shown wherever the app credits its maker. */
const val DEVELOPER_NAME = "ADON DOMINIC"

/** Settings > Appearance: dark, light or follow the phone, and the accent colour. Changes apply at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceCard(mode: String, accentKey: String, onChange: (mode: String, accent: String) -> Unit) {
    AdCard(Modifier.testTag("setting_appearance")) {
        Text("Theme", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AdColors.Surface2).padding(4.dp).selectableGroup()) {
            ThemeMode.all.forEach { (key, label) ->
                val selected = mode == key
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (selected) AdColors.Blue else Color.Transparent)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onChange(key, accentKey) })
                        .padding(vertical = 10.dp).testTag("theme_$key"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = if (selected) AdColors.Black else AdColors.Text, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Accent colour", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Accent.entries.forEach { a ->
                val selected = accentKey == a.key
                val swatch = Color(if (AdColors.isLight) a.light else a.dark)
                val ring by animateDpAsState(if (selected) 3.dp else 0.dp, label = "swatchRing")
                Box(
                    Modifier.size(44.dp).border(ring, AdColors.Text, CircleShape).padding(5.dp).clip(CircleShape).background(swatch)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onChange(mode, a.key) })
                        .semantics { contentDescription = a.label }.testTag("accent_${a.key}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = AdColors.Black, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "${Accent.of(accentKey).label}. Dark uses pure black to save battery on OLED screens. Scanned documents, receipts and the home-screen widget keep their own colours.",
            color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The app mark: the letters inside two arcs that turn slowly in opposite directions. */
@Composable
private fun AnimatedMark() {
    val turn by cycle(14_000)
    val breathe by pulse(2400)
    val accent = AdColors.Blue; val soft = AdColors.BlueSoft
    Box(
        Modifier.size(132.dp).drawBehind {
            val stroke = 5.dp.toPx()
            val outer = size.minDimension - stroke
            val o = Offset(stroke / 2f, stroke / 2f)
            drawArc(accent, turn * 360f, 250f, false, o, androidx.compose.ui.geometry.Size(outer, outer), style = Stroke(stroke, cap = StrokeCap.Round))
            val inset = 12.dp.toPx()
            drawArc(soft.copy(alpha = 0.5f + 0.4f * breathe), -turn * 360f, 130f, false, Offset(inset, inset), androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset), style = Stroke(stroke * 0.6f, cap = StrokeCap.Round))
        },
        contentAlignment = Alignment.Center,
    ) {
        Text("AD", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = AdColors.Text)
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    ScreenScaffold(title = "About", onBack = onBack) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp).testTag("about"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                AuroraBox(Modifier.fillMaxWidth().enterStagger(0)) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AnimatedMark()
                        Spacer(Modifier.height(16.dp))
                        Text("AD ONE", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AdColors.Text, modifier = Modifier.semantics { heading() })
                        Text("Your life, in one private app", color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(6.dp))
                        Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = AdColors.BlueSoft, style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag("about_version"))
                    }
                }
            }
            item {
                AdCard(Modifier.enterStagger(1).testTag("about_developer")) {
                    Text("Developer", color = AdColors.TextDim, style = MaterialTheme.typography.labelMedium)
                    Text(DEVELOPER_NAME, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = AdColors.Text)
                    Text("Designed and built as a personal all-in-one app.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { SectionHeader("What AD ONE is") }
            item {
                AdCard(Modifier.enterStagger(2)) {
                    Fact("Private by design", "No account, no ads, no analytics. Your records stay on this phone unless you choose to back up or sync.")
                    Fact("Works offline", "Only weather, news and optional sync use the internet.")
                    Fact("Protected", "Vault, two-factor codes and ID copies are encrypted with a key held by the phone's secure hardware.")
                    Fact("Looks after itself", "Checks its records at every start, keeps safety copies and recovers from errors.")
                }
            }
            item { SectionHeader("Open-source components") }
            item {
                AdCard(Modifier.enterStagger(3)) {
                    Text(
                        "AD ONE is built with Android Jetpack (Compose, Room, WorkManager, DataStore, CameraX, Biometric), Kotlin and kotlinx.coroutines, " +
                            "ZXing, PDFBox-Android and ExifInterface, all under the Apache License 2.0, and Google ML Kit text recognition under its own terms. " +
                            "Weather data comes from Open-Meteo.",
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            item {
                Text("© ${java.time.Year.now().value} $DEVELOPER_NAME", color = AdColors.TextDim, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
            }
        }
    }
}

@Composable
private fun Fact(title: String, text: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = AdColors.Text)
        Text(text, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}
