package com.royna.sched

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

private const val mapHost = "appassets.androidplatform.net"
private const val copyrightUrl = "https://www.openstreetmap.org/copyright"
private val mapAssets = mapOf(
    "index.html" to "text/html", "picker.js" to "application/javascript",
    "leaflet.js" to "application/javascript", "leaflet.css" to "text/css",
)

private fun WebView.updateMapViewport() {
    if (width > 0 && height > 0) {
        evaluateJavascript("window.setMapViewport && window.setMapViewport($width, $height)", null)
    }
}

internal fun Worksite.coordinates(): String =
    String.format(Locale.KOREA, "위도 %.4f · 경도 %.4f", latitude, longitude)

@Composable
fun WorksiteMapDialog(initial: Worksite?, onDismiss: () -> Unit, onSelect: (Worksite) -> Unit) {
    var latitude by rememberSaveable { mutableStateOf(initial?.latitude) }
    var longitude by rememberSaveable { mutableStateOf(initial?.longitude) }
    var confirmClose by rememberSaveable { mutableStateOf(false) }
    val selected = latitude?.let { lat -> longitude?.let { lon -> Worksite(lat, lon) } }
    fun close() {
        if (selected != initial) confirmClose = true else onDismiss()
    }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.padding(12.dp).widthIn(max = 560.dp).heightIn(max = 610.dp)
            .fillMaxWidth().fillMaxHeight(.94f), shape = MaterialTheme.shapes.extraLarge) {
            Column {
                Text("근무지 선택", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 20.dp, top = 16.dp))
                Text("지도를 확대하고 근무지를 눌러 주세요.", style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                WorksiteMap(selected, Modifier.fillMaxWidth().weight(1f)) { point ->
                    latitude = point.latitude
                    longitude = point.longitude
                }
                Text(selected?.coordinates() ?: "선택한 위치 없음", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 20.dp, top = 10.dp))
                Row(Modifier.align(Alignment.End).padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = ::close) { Text("닫기") }
                    Button(enabled = selected != null, onClick = { selected?.let(onSelect) }) { Text("이 위치 사용") }
                }
            }
        }
    }
    if (confirmClose) UnsavedChangesDialog(onSave = { selected?.let(onSelect) }, onDiscard = onDismiss,
        onContinue = { confirmClose = false }, saveEnabled = selected != null)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WorksiteMap(initial: Worksite?, modifier: Modifier, onPoint: (Worksite) -> Unit) {
    val onPointSelected by rememberUpdatedState(onPoint)
    val background = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    AndroidView(modifier = modifier, factory = { context ->
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.userAgentString = settings.userAgentString + " Scheduler/com.royna.sched"
            addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) updateMapViewport()
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.updateMapViewport()
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == "tile.openstreetmap.org") return null
                    if (uri.scheme == "https" && uri.host == mapHost) {
                        val file = uri.path?.removePrefix("/worksite/")
                        val mime = mapAssets[file]
                        if (mime != null) return WebResourceResponse(mime, "UTF-8", context.assets.open("worksite/$file"))
                    }
                    return WebResourceResponse("text/plain", "UTF-8", null)
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    if (request.isForMainFrame && uri.scheme == "https" && uri.host == mapHost && uri.path == "/pick") {
                        val lat = uri.getQueryParameter("lat")?.toDoubleOrNull()
                        val lon = uri.getQueryParameter("lon")?.toDoubleOrNull()
                        if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0)
                            onPointSelected(Worksite(lat, lon))
                    } else if (request.hasGesture() && uri.toString() == copyrightUrl) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }
                    return true
                }
            }
            val url = Uri.parse("https://$mapHost/worksite/index.html").buildUpon()
            if (initial != null) {
                url.appendQueryParameter("lat", initial.latitude.toString())
                url.appendQueryParameter("lon", initial.longitude.toString())
            }
            loadUrl(url.build().toString())
        }
    }, onRelease = { it.stopLoading(); it.destroy() }, update = { it.setBackgroundColor(background) })
}
