package com.adone.app.feature.reading.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdColors
import com.adone.app.feature.reading.data.CoverStore
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.Covers

/** The colours of one drawn cover, for the light or the dark theme. */
private class CoverColors(val top: Color, val bottom: Color, val ink: Color, val inkDim: Color, val accent: Color)

private fun coverColors(hue: Float, light: Boolean): CoverColors {
    val second = (hue + 24f) % 360f
    return if (light) CoverColors(
        top = Color.hsl(hue, 0.55f, 0.84f), bottom = Color.hsl(second, 0.50f, 0.72f),
        ink = Color(0xFF15171D), inkDim = Color(0xFF3A3F4A), accent = Color.hsl(hue, 0.60f, 0.34f),
    ) else CoverColors(
        top = Color.hsl(hue, 0.42f, 0.26f), bottom = Color.hsl(second, 0.48f, 0.15f),
        ink = Color(0xFFF5F2EA), inkDim = Color(0xFFC9C5BC), accent = Color.hsl(hue, 0.70f, 0.70f),
    )
}

/**
 * A book's cover, 2 wide by 3 high. By default a drawn cover: its colour comes from the shelf and the book
 * id, so a shelf looks like a set and every book is still its own. With [realCovers] on, the real cover
 * replaces it once it has arrived (see [CoverStore]); anything that goes wrong simply leaves the drawn one.
 * The cover is decoration: the title and author are always written next to it, so screen readers skip it.
 */
@Composable
internal fun BookCover(book: Book, realCovers: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(
        initialValue = if (realCovers) CoverStore.get(context).cached(book.id)?.asImageBitmap() else null,
        book.id, realCovers,
    ) {
        // Composed only while the book is on screen; leaving the screen cancels the download.
        value = if (realCovers) CoverStore.get(context).cover(book)?.asImageBitmap() else null
    }
    val light = AdColors.isLight
    val colors = remember(book.id, book.category, light) { coverColors(Covers.hue(book.category, book.id).toFloat(), light) }
    val style = remember(book.id) { Covers.style(book.id) }
    BoxWithConstraints(
        modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))
            .background(Brush.verticalGradient(listOf(colors.top, colors.bottom)))
            .clearAndSetSemantics {},
    ) {
        val shown = image
        if (shown != null) {
            Image(shown, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            DrawnCover(book, colors, style, maxWidth)
        }
    }
}

@Composable
private fun DrawnCover(book: Book, colors: CoverColors, style: Int, width: Dp) {
    // Type grows with the cover, so the same design works as a thumbnail and on the book page.
    val titleSize = (width.value * 0.12f).coerceIn(7f, 22f).sp
    val authorSize = (width.value * 0.08f).coerceIn(6f, 14f).sp
    val pad = (width.value * 0.09f).coerceIn(4f, 16f).dp
    val small = width < 72.dp
    val titleLines = if (small) 4 else 5
    val title: @Composable (TextAlign) -> Unit = { align ->
        Text(
            book.title, color = colors.ink, fontSize = titleSize, lineHeight = titleSize * 1.12f, fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.SemiBold, maxLines = titleLines, overflow = TextOverflow.Ellipsis, textAlign = align,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val author: @Composable (TextAlign) -> Unit = { align ->
        if (!small && book.author.isNotBlank()) Text(
            Covers.firstAuthor(book.author), color = colors.inkDim, fontSize = authorSize, lineHeight = authorSize * 1.15f,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = align, modifier = Modifier.fillMaxWidth(),
        )
    }
    when (style) {
        // A band across the top, title under it, author at the foot.
        0 -> Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(pad).background(colors.accent))
            Column(Modifier.weight(1f).padding(pad), verticalArrangement = Arrangement.SpaceBetween) {
                title(TextAlign.Start)
                author(TextAlign.Start)
            }
        }
        // A spine down the left side.
        1 -> Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxHeight().width(pad * 0.7f).background(colors.accent))
            Column(Modifier.weight(1f).fillMaxHeight().padding(pad), verticalArrangement = Arrangement.Center) {
                title(TextAlign.Start)
                Spacer(Modifier.height(pad * 0.6f))
                author(TextAlign.Start)
            }
        }
        // Centred title over a short rule, as on a classic edition.
        else -> Column(
            Modifier.fillMaxSize().padding(pad),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            title(TextAlign.Center)
            Spacer(Modifier.height(pad * 0.6f))
            Box(Modifier.width(width * 0.3f).height(2.dp).background(colors.accent))
            Spacer(Modifier.height(pad * 0.6f))
            author(TextAlign.Center)
        }
    }
}

/** The small "New" marker on a book that arrived with a recently added pack. */
@Composable
internal fun NewBadge(modifier: Modifier = Modifier) {
    Text(
        "New", color = AdColors.Black, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = modifier.clip(RoundedCornerShape(50)).background(AdColors.Blue).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
