package com.royna.sched

import android.content.Intent
import android.graphics.PointF
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val surface = colorResource(R.color.scheduler_surface)
            val palette = if (isSystemInDarkTheme()) darkColorScheme(
                primary = Color(0xFFCAC3FB), secondaryContainer = Color(0xFF45405F),
                background = surface, surface = surface
            ) else lightColorScheme(
                primary = Color(0xFF5B5391), primaryContainer = Color(0xFFE6E1FF),
                secondaryContainer = Color(0xFFEAE5FB), background = surface, surface = surface
            )
            MaterialTheme(colorScheme = palette) {
                Surface(Modifier.fillMaxSize()) { SchedulerApp() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Integrations.refresh(this)
    }

    @Composable
    private fun SchedulerApp() {
        val store = remember { Store(this) }
        var rosters by remember { mutableStateOf(store.loadRosters()) }
        var prefs by remember { mutableStateOf(store.loadPrefs()) }
        var screen by rememberSaveable { mutableStateOf("home") }
        var source by rememberSaveable { mutableStateOf<String?>(null) }
        var corners by rememberSaveable { mutableStateOf(floatArrayOf()) }
        var attempt by rememberSaveable { mutableIntStateOf(0) }
        val reviewStates = rememberSaveableStateHolder()
        val homeState = rememberSaveableStateHolder()
        var scanned by remember { mutableStateOf<ScanResult?>(null) }
        var focusMonth by rememberSaveable { mutableStateOf<String?>(null) }
        var error by rememberSaveable { mutableStateOf<String?>(null) }
        var notice by remember { mutableStateOf<String?>(null) }
        val snackbar = remember { SnackbarHostState() }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                source?.let { reviewStates.removeState("review:$it:$attempt") }
                if (source != uri.toString()) source?.let { releaseSource(Uri.parse(it)) }
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                source = uri.toString()
                scanned = null
                corners = floatArrayOf()
                error = null
                attempt++
                screen = "scan"
            }
        }
        val openPicture = { picker.launch(arrayOf("image/*")) }
        fun leaveImport() {
            source?.let { reviewStates.removeState("review:$it:$attempt") }
            source?.let { releaseSource(Uri.parse(it)) }
            source = null
            scanned = null
            corners = floatArrayOf()
            error = null
            screen = "home"
        }
        fun refreshAfterSave() {
            Integrations.refresh(this) { message -> if (message != null) notice = message }
        }
        val uri = source?.let(Uri::parse)
        val needsScan = screen == "scan" || (screen == "review" && scanned == null)
        LaunchedEffect(needsScan, source, attempt) {
            if (!needsScan || uri == null) return@LaunchedEffect
            try {
                val points = corners.asList().chunked(2).map { PointF(it[0], it[1]) }
                scanned = withContext(Dispatchers.Default) { recognizeRoster(this@MainActivity, uri, points) }
                screen = "review"
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = failure.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "사진 판독을 완료하지 못했어요 (${failure.javaClass.simpleName}). 실패한 행·열을 특정할 수 없어요."
                screen = "error"
            }
        }
        LaunchedEffect(notice) {
            notice?.let {
                snackbar.showSnackbar(it, withDismissAction = true)
                notice = null
            }
        }
        // Loaded editors and the photo adjustment screen own their back behavior.
        BackHandler(enabled = needsScan || screen == "error") { leaveImport() }
        val screenArea = if (screen == "home") Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()
        Box(screenArea) {
            when {
                screen == "settings" -> SettingsScreen(prefs, rosters, onSave = { revised ->
                    runCatching { store.savePrefs(revised) }.onSuccess {
                        prefs = store.loadPrefs()
                        screen = "home"
                        refreshAfterSave()
                    }.onFailure { notice = it.message }
                }, onBack = { screen = "home" })
                screen == "adjust" && uri != null -> AdjustPhotoScreen(uri, onConfirm = { points ->
                    reviewStates.removeState("review:$source:$attempt")
                    corners = points.flatMap { listOf(it.x, it.y) }.toFloatArray()
                    error = null
                    scanned = null
                    attempt++
                    screen = "scan"
                }, onBack = { if (scanned != null) screen = "review" else screen = "error" })
                screen == "review" && scanned != null && uri != null -> reviewStates.SaveableStateProvider("review:$source:$attempt") {
                    ReviewScreen(scanned!!, uri, rosters, onSave = { revised ->
                        runCatching { store.saveRoster(revised) }.onSuccess {
                            rosters = store.loadRosters()
                            focusMonth = revised.month.toString()
                            homeState.removeState("home")
                            leaveImport()
                            notice = "${revised.month.monthValue}월 근무표를 적용했어요"
                            refreshAfterSave()
                        }.onFailure { notice = it.message }
                    }, onBack = { leaveImport() }, onAdjust = { screen = "adjust" })
                }
                needsScan || screen == "error" -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (needsScan) {
                        CircularProgressIndicator()
                        Text("근무표를 읽고 있어요", style = MaterialTheme.typography.titleLarge)
                    } else {
                        Text("사진을 확인해 주세요", style = MaterialTheme.typography.titleLarge)
                        Text(error.orEmpty(), textAlign = TextAlign.Center)
                        Button(onClick = { screen = "adjust" }) { Text("표의 네 모서리 지정") }
                        OutlinedButton(onClick = openPicture) { Text("다른 사진 선택") }
                    }
                    TextButton(onClick = { leaveImport() }) { Text("돌아가기") }
                }
                else -> homeState.SaveableStateProvider("home") {
                    HomeScreen(rosters, prefs, openPicture, { screen = "settings" }, focusMonth?.let(YearMonth::parse),
                        onSaveDay = { date, changes ->
                            runCatching { store.saveDay(date, changes) }.fold(
                                onSuccess = {
                                    rosters = store.loadRosters()
                                    notice = "${date.monthValue}월 ${date.dayOfMonth}일 근무를 저장했어요"
                                    refreshAfterSave()
                                    null
                                },
                                onFailure = { failure ->
                                    rosters = store.loadRosters()
                                    failure.localizedMessage ?: "근무를 저장하지 못했어요."
                                },
                            )
                        })
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
    private fun releaseSource(uri: Uri) {
        runCatching { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
