package com.royna.sched

import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val cornerSaver = Saver<SnapshotStateList<Offset>, FloatArray>(
    save = { corners -> corners.flatMap { listOf(it.x, it.y) }.toFloatArray() },
    restore = { values -> mutableStateListOf<Offset>().apply {
        for (i in values.indices step 2) add(Offset(values[i], values[i + 1]))
    } }
)

@Composable
fun AdjustPhotoScreen(uri: Uri, onConfirm: (List<PointF>) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var error by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        try { bitmap = withContext(Dispatchers.IO) { loadRosterImage(context, uri) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    val corners = rememberSaveable(uri.toString(), saver = cornerSaver) { mutableStateListOf(Offset.Zero, Offset(1f, 0f), Offset(1f, 1f), Offset(0f, 1f)) }
    var selected by rememberSaveable(uri.toString()) { mutableIntStateOf(0) }
    val currentSelected by rememberUpdatedState(selected)
    val valid = corners.indices.all { i ->
        val edge = corners[(i + 1) % 4] - corners[i]
        val next = corners[(i + 2) % 4] - corners[(i + 1) % 4]
        edge.x * next.y - edge.y * next.x > .003f
    }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("뒤로") }
            Text("사진 영역 조정", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        }
        Text("제목부터 하단 인원표까지 들어오게 종이의 네 모서리를 맞춰 주세요. 점을 끌거나 모서리를 고른 뒤 사진을 누르면 돼요.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("왼쪽 위", "오른쪽 위", "오른쪽 아래", "왼쪽 아래").forEachIndexed { i, label ->
                FilterChip(i == selected, { selected = i }, label = { Text(label) })
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(8.dp),
            contentAlignment = Alignment.Center) {
            val source = bitmap
            if (source == null) {
                if (error) Text("사진을 열 수 없어요.") else CircularProgressIndicator()
            } else {
                val accent = MaterialTheme.colorScheme.primary
                Box(Modifier.aspectRatio(source.width.toFloat() / source.height)
                    .pointerInput(source) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val nearest = corners.indices.minByOrNull { j ->
                                (down.position - Offset(corners[j].x * w, corners[j].y * h)).getDistance()
                            } ?: 0
                            val distance = (down.position - Offset(corners[nearest].x * w, corners[nearest].y * h)).getDistance()
                            val index = if (distance <= 28.dp.toPx()) nearest else currentSelected
                            selected = index
                            fun setPoint(p: Offset) {
                                corners[index] = Offset((p.x / w).coerceIn(0f, 1f), (p.y / h).coerceIn(0f, 1f))
                            }
                            setPoint(down.position)
                            down.consume()
                            do {
                                val event = awaitPointerEvent()
                                val finger = event.changes.firstOrNull { it.id == down.id } ?: break
                                setPoint(finger.position)
                                finger.consume()
                            } while (finger.pressed)
                        }
                    }) {
                    Image(source.asImageBitmap(), "원근 보정할 사진", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize()) {
                        val pts = corners.map { Offset(it.x * size.width, it.y * size.height) }
                        val path = Path().apply {
                            moveTo(pts[0].x, pts[0].y)
                            pts.drop(1).forEach { lineTo(it.x, it.y) }
                            close()
                        }
                        drawPath(path, accent.copy(alpha = .09f))
                        drawPath(path, accent, style = Stroke(2.dp.toPx()))
                        pts.forEachIndexed { i, p ->
                            drawCircle(Color.White, if (i == selected) 10.dp.toPx() else 7.dp.toPx(), p)
                            drawCircle(accent, if (i == selected) 7.dp.toPx() else 4.dp.toPx(), p)
                        }
                    }
                }
            }
        }
        if (!valid) Text("네 점이 시계 방향으로 종이를 둘러싸도록 조정해 주세요.", color = MaterialTheme.colorScheme.error)
        Button(enabled = bitmap != null && valid, modifier = Modifier.fillMaxWidth(),
            onClick = { onConfirm(corners.map { PointF(it.x, it.y) }) }) { Text("보정하고 다시 읽기") }
    }
}
