package com.adone.app.feature.webadmin.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.feature.webadmin.data.Shots
import com.adone.app.feature.webadmin.data.WebStore
import com.adone.app.feature.webadmin.domain.WebTime
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.domain.WebUrls
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The browser view used for a capture. Locked down: no file or content access, no geolocation, no pop-ups,
 * no third-party cookies, safe browsing on, mixed content refused, nothing cached; only http(s) navigations;
 * every permission request and script dialog is declined. It is created for one capture and destroyed after it.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
private fun newShotWebView(context: Context, onFinished: () -> Unit, onFailed: (String) -> Unit): WebView {
    val w = WebView(context)
    w.settings.apply {
        javaScriptEnabled = true // pages are compared as visitors see them, and most need scripts to render
        domStorageEnabled = true // deleted again in destroyShotWebView
        allowFileAccess = false
        allowContentAccess = false
        setGeolocationEnabled(false)
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        mediaPlaybackRequiresUserGesture = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        safeBrowsingEnabled = true
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        useWideViewPort = false
        loadWithOverviewMode = false
        setSupportZoom(false)
    }
    // 100% = one CSS pixel per physical pixel, so the view's pixel width is the page's viewport width.
    w.setInitialScale(100)
    w.isVerticalScrollBarEnabled = false
    w.isHorizontalScrollBarEnabled = false
    // The preview is not for browsing: touches are swallowed, so nothing on the page can be tapped.
    w.setOnTouchListener { _, _ -> true }
    CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
    w.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val scheme = request?.url?.scheme?.lowercase()
            return scheme != "http" && scheme != "https"
        }

        override fun onPageFinished(view: WebView?, url: String?) { onFinished() }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (request?.isForMainFrame == true) onFailed("The page could not be loaded" + (error?.description?.let { " ($it)." } ?: "."))
        }

        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            handler?.cancel()
            onFailed("The page's certificate is not trusted, so it was not loaded.")
        }
    }
    w.webChromeClient = object : WebChromeClient() {
        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean { result?.cancel(); return true }
        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean { result?.cancel(); return true }
        override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?): Boolean { result?.cancel(); return true }
        override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean { result?.confirm(); return true }
        override fun onPermissionRequest(request: PermissionRequest?) { request?.deny() }
        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) { callback?.invoke(origin, false, false) }
    }
    return w
}

private fun destroyShotWebView(w: WebView) {
    try {
        w.stopLoading()
        w.clearHistory()
        w.clearCache(true)
        w.clearFormData()
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
    } catch (t: Throwable) { /* the view is going away either way */ }
    try {
        // No other part of AD ONE uses a WebView, so everything it stored belongs to this capture.
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    } catch (t: Throwable) { /* no WebView provider: nothing was stored */ }
}

/** Loads [url] at each width in turn and hands over one picture per width. Shown on screen while it works. */
@Composable
private fun CaptureStage(url: String, onStatus: (String) -> Unit, onShot: suspend (Shots.Profile, Bitmap) -> Unit, onDone: (String?) -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(0) }
    var finished by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    val webView = remember { try { newShotWebView(context, { finished++ }, { failure = it }) } catch (t: Throwable) { null } }
    DisposableEffect(Unit) { onDispose { if (webView != null) destroyShotWebView(webView) } }
    if (webView == null) {
        LaunchedEffect(Unit) { onDone("This phone's WebView component is not available right now, so the page cannot be drawn.") }
        return
    }
    val profile = Shots.PROFILES[index]
    LaunchedEffect(index) {
        finished = 0
        failure = null
        onStatus("Loading the ${profile.label} view")
        webView.settings.userAgentString = profile.userAgent
        delay(400) // the view takes its new size first, so the page is laid out at the right width
        webView.loadUrl(url)
        // A page that never reports "finished" is captured as it stands after 30 seconds.
        withTimeoutOrNull(30_000) { snapshotFlow { finished > 0 || failure != null }.first { it } }
        val problem = failure
        if (problem != null) { onDone(problem); return@LaunchedEffect }
        delay(2_500) // late images, fonts and scripts
        val bitmap = try {
            Bitmap.createBitmap(profile.width, profile.height, Bitmap.Config.ARGB_8888).also { webView.draw(android.graphics.Canvas(it)) }
        } catch (t: Throwable) {
            null
        }
        if (bitmap == null) { onDone("The picture could not be taken (not enough memory)."); return@LaunchedEffect }
        onShot(profile, bitmap)
        if (index < Shots.PROFILES.size - 1) index++ else onDone(null)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val scale = (constraints.maxWidth.toFloat() / profile.width).coerceAtMost(1.5f)
        val widthDp = with(density) { profile.width.toDp() }
        val heightDp = with(density) { profile.height.toDp() }
        Box(Modifier.fillMaxWidth().height(heightDp * scale).clipToBounds(), contentAlignment = Alignment.Center) {
            AndroidView(factory = { webView }, modifier = Modifier.requiredSize(widthDp, heightDp).graphicsLayer { scaleX = scale; scaleY = scale })
        }
    }
}

@Composable
private fun BeforeAfter(before: Bitmap, after: Bitmap) {
    var fraction by remember { mutableFloatStateOf(0.5f) }
    val beforeImage = remember(before) { before.asImageBitmap() }
    val afterImage = remember(after) { after.asImageBitmap() }
    val divider = AdColors.Blue
    Box(Modifier.fillMaxWidth().aspectRatio(after.width / after.height.toFloat()).clip(RoundedCornerShape(12.dp))) {
        Image(afterImage, contentDescription = "Newest screenshot", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Image(
            beforeImage, contentDescription = "Previous screenshot, shown left of the divider",
            modifier = Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * fraction) { this@drawWithContent.drawContent() } },
            contentScale = ContentScale.FillBounds,
        )
        Canvas(Modifier.fillMaxSize()) { drawLine(divider, Offset(size.width * fraction, 0f), Offset(size.width * fraction, size.height), strokeWidth = 2.dp.toPx()) }
    }
    Slider(value = fraction, onValueChange = { fraction = it }, modifier = Modifier.fillMaxWidth().testTag("web_shot_slider").semantics { contentDescription = "Before and after divider" })
    Text("Left of the line: before. Right: now. Drag to compare.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
}

/** Screenshot comparison. The capture runs on this screen (never in the background) because it needs a live browser view. */
@Composable
internal fun ShotsContent(padding: PaddingValues, input: String, onInput: (String) -> Unit, siteIdFor: (String) -> String?) {
    val context = LocalContext.current
    val dir = remember { WebStore.get(context).shotsDir() }
    var capturing by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var inputError by remember { mutableStateOf<String?>(null) }
    var profileIndex by rememberSaveable { mutableIntStateOf(0) }
    var highlight by rememberSaveable { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var comparison by remember { mutableStateOf<Shots.Comparison?>(null) }
    var single by remember { mutableStateOf<Bitmap?>(null) }
    var singleAt by remember { mutableStateOf(0L) }

    val url = WebUrls.normalise(input)
    val key = if (url == null) null else Shots.keyFor(siteIdFor(url), url)
    val profile = Shots.PROFILES[profileIndex.coerceIn(0, Shots.PROFILES.size - 1)]

    LaunchedEffect(key, profileIndex, version) {
        comparison = null
        single = null
        if (key != null) {
            val c = Shots.compareLatest(dir, key, profile)
            if (c != null) comparison = c else {
                val newest = Shots.files(dir, key, profile).lastOrNull()
                if (newest != null) { single = Shots.load(newest); singleAt = Shots.timeOf(newest) }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        AdCard {
            Text(toolNote(WebTool.SHOTS), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            Spacer(Modifier.height(10.dp))
            TextInput(input, { onInput(it.trim()); inputError = null }, "Address", modifier = Modifier.testTag("web_tool_input"), error = inputError, keyboardType = KeyboardType.Uri, placeholder = "https://example.com", maxLength = 2000)
            Spacer(Modifier.height(10.dp))
            if (capturing != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2)
                Text(status, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 8.dp))
            } else {
                Button(
                    onClick = {
                        message = null
                        when {
                            url == null -> inputError = "Enter a web address such as example.com"
                            !url.startsWith("https://") -> inputError = "Screenshots need an https:// address: AD ONE does not load pages over plain http."
                            else -> capturing = url
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("web_capture"),
                ) { Text("Capture now") }
            }
            val note = message
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = AdColors.Bad, modifier = Modifier.padding(top = 8.dp))
        }

        val target = capturing
        if (target != null && key != null) {
            Spacer(Modifier.height(12.dp))
            CaptureStage(
                target, onStatus = { status = it },
                onShot = { p, bitmap -> if (!Shots.save(dir, key, p, bitmap, System.currentTimeMillis())) message = "A picture could not be saved." },
                onDone = { problem -> capturing = null; if (problem != null) message = problem; version++ },
            )
        }

        Spacer(Modifier.height(12.dp))
        ChipRow(Shots.PROFILES, profile, { profileIndex = Shots.PROFILES.indexOf(it) }, label = { it.label })
        Spacer(Modifier.height(8.dp))
        val c = comparison
        val one = single
        when {
            c != null -> {
                val changed = String.format(java.util.Locale.US, "%.2f", c.percent)
                AdCard {
                    Text("$changed% of the picture changed", style = MaterialTheme.typography.titleMedium, color = if (c.percent < 0.5) AdColors.Good else if (c.percent < 10.0) AdColors.Warn else AdColors.Bad)
                    Text("Before: ${WebTime.dateTime(c.beforeAt)} · Now: ${WebTime.dateTime(c.afterAt)}. A pixel counts as changed when a colour channel differs by more than 24 of 255. Rotating banners, ads and animations change pictures too.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    SwitchRow("Highlight differences", highlight, { highlight = it }, description = "Changed pixels in red on a pale copy of the new picture")
                }
                Spacer(Modifier.height(8.dp))
                if (highlight) {
                    val image = remember(c) { c.highlight.asImageBitmap() }
                    Image(image, contentDescription = "Differences highlighted in red", modifier = Modifier.fillMaxWidth().aspectRatio(c.after.width / c.after.height.toFloat()).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillBounds)
                } else BeforeAfter(c.before, c.after)
            }
            one != null -> {
                val image = remember(one) { one.asImageBitmap() }
                Text("One picture so far, from ${WebTime.dateTime(singleAt)}. Capture again later to compare. The last ${Shots.KEEP} per width are kept.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Spacer(Modifier.height(8.dp))
                Image(image, contentDescription = "Screenshot", modifier = Modifier.fillMaxWidth().aspectRatio(one.width / one.height.toFloat()).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillBounds)
            }
            else -> Text(if (key == null) "Enter an address to see its screenshots." else "No screenshots of this address at this width yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        Spacer(Modifier.height(16.dp))
        Text(PRIVACY_LINE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}
