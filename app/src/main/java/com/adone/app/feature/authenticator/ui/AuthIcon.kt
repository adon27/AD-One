package com.adone.app.feature.authenticator.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdColors
import com.adone.app.feature.authenticator.data.AuthIconStore
import com.adone.app.feature.authenticator.domain.IssuerIcons

/**
 * The picture in front of an account: an installed app's icon or (when switched on) the website's icon, and
 * until one is found, or when none is, a coloured tile with the first letter. Decorative: the name is right
 * next to it, so it has no content description.
 *
 * [issuer] is the only thing given to the icon store. [fallbackName] (issuer, or the account name when the
 * issuer is empty) is used on screen only, for the letter and its colour.
 */
@Composable
internal fun AuthIcon(
    issuer: String,
    fallbackName: String,
    letterOnly: Boolean,
    online: Boolean,
    store: AuthIconStore,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(issuer, letterOnly, online) {
        mutableStateOf<Bitmap?>(if (letterOnly || issuer.isBlank()) null else store.peek(issuer, online))
    }
    LaunchedEffect(issuer, letterOnly, online) {
        if (!letterOnly && issuer.isNotBlank() && bitmap == null) bitmap = store.load(issuer, online)
    }
    val shape = RoundedCornerShape(10.dp)
    val shown = bitmap?.takeIf { !it.isRecycled }
    Box(modifier.size(40.dp).clip(shape).testTag("auth_icon"), contentAlignment = Alignment.Center) {
        if (shown != null) {
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val background = remember(fallbackName, AdColors.isLight) { IssuerIcons.tileArgb(fallbackName, AdColors.isLight) }
            Box(
                Modifier.fillMaxSize().background(Color(background), shape).border(1.dp, AdColors.Hairline, shape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    remember(fallbackName) { IssuerIcons.letter(fallbackName) },
                    color = Color(IssuerIcons.onTileArgb(background)),
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
        }
    }
}
