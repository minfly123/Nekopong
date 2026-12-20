package com.piizx.motionflow

import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

private val bg = Color(0xFF0B0D14)
private val panel = Color(0xFF151925)
private val violet = Color(0xFF9B82FF)
private val cyan = Color(0xFF55D6E8)
private val muted = Color(0xFF8C95A8)

data class MotionKeyframe(
    val time: Float, val x: Float, val y: Float, val scale: Float,
    val rotation: Float, val opacity: Float, val easing: String = "Linear"
)

data class MotionLayer(
    val id: Int, val title: String, val kind: String,
    val x: Float = .5f, val y: Float = .5f, val endX: Float = .78f, val endY: Float = .35f,
    val scale: Float = 1f, val endScale: Float = 1.25f,
    val rotation: Float = 0f, val endRotation: Float = 18f,
    val opacity: Float = 1f, val endOpacity: Float = 1f,
    val color: Long = 0xFF9B82FF,
    val keyframes: List<MotionKeyframe> = emptyList(),
    val mediaUri: String? = null,
    val visible: Boolean = true,
    val startTime: Float = 0f,
    val endTime: Float = 1f,
    val textContent: String = title,
    val fontSize: Float = 26f,
    val textAlign: String = "Center"
)

private fun easeValue(t: Float, mode: String): Float {
    val v = t.coerceIn(0f, 1f)
    return when (mode) {
        "Ease In" -> v * v
        "Ease Out" -> 1f - (1f - v) * (1f - v)
        "Ease In Out" -> if (v < .5f) 2f * v * v else 1f - (-2f * v + 2f).let { it * it } / 2f
        "Smooth" -> v * v * (3f - 2f * v)
        "Back" -> { val s = 1.70158f; 1f + (s + 1f) * (v - 1f).let { it * it * it } + s * (v - 1f) * (v - 1f) }
        else -> v
    }
}

private fun MotionLayer.sample(at: Float): MotionKeyframe {
    if (keyframes.isEmpty()) {
        val t = at.coerceIn(0f, 1f)
        return MotionKeyframe(t, x + (endX - x) * t, y + (endY - y) * t,
            scale + (endScale - scale) * t, rotation + (endRotation - rotation) * t,
            opacity + (endOpacity - opacity) * t)
    }
    val frames = keyframes.sortedBy { it.time }
    if (at <= frames.first().time) return frames.first()
    if (at >= frames.last().time) return frames.last()
    val pair = frames.zipWithNext().first { at >= it.first.time && at <= it.second.time }
    val a = pair.first
    val b = pair.second
    val raw = ((at - a.time) / (b.time - a.time).coerceAtLeast(.0001f)).coerceIn(0f, 1f)
    val t = easeValue(raw, a.easing)
    fun mix(v1: Float, v2: Float) = v1 + (v2 - v1) * t
    return MotionKeyframe(at, mix(a.x,b.x), mix(a.y,b.y), mix(a.scale,b.scale),
        mix(a.rotation,b.rotation), mix(a.opacity,b.opacity), a.easing)
}

private fun MotionLayer.initialFrames(): List<MotionKeyframe> = listOf(
    MotionKeyframe(0f, x, y, scale, rotation, opacity),
    MotionKeyframe(1f, endX, endY, endScale, endRotation, endOpacity)
)

private fun MotionLayer.putKeyframe(at: Float): MotionLayer {
    val seeded = if (keyframes.isEmpty()) copy(keyframes = initialFrames()) else this
    val frame = seeded.sample(at).copy(time = at.coerceIn(0f, 1f))
    val next = seeded.keyframes.filterNot { kotlin.math.abs(it.time - frame.time) < .015f } + frame
    return seeded.copy(keyframes = next.sortedBy { it.time })
}

private fun MotionLayer.editAt(at: Float, transform: (MotionKeyframe) -> MotionKeyframe): MotionLayer {
    if (keyframes.isEmpty()) return copy(keyframes = initialFrames()).editAt(at, transform)
    val current = keyframes.firstOrNull { kotlin.math.abs(it.time - at) < .015f }
    val base = current ?: sample(at).copy(time = at.coerceIn(0f, 1f))
    val updated = transform(base).copy(time = base.time)
    return copy(keyframes = (keyframes.filterNot { kotlin.math.abs(it.time - base.time) < .015f } + updated).sortedBy { it.time })
}

private fun MotionLayer.removeKeyframe(at: Float): MotionLayer =
    copy(keyframes = keyframes.filterNot { kotlin.math.abs(it.time - at) < .025f })

private fun MotionLayer.moveKeyframe(from: Float, to: Float): MotionLayer {
    val target = to.coerceIn(0f, 1f)
    val moving = keyframes.minByOrNull { kotlin.math.abs(it.time - from) } ?: return this
    if (kotlin.math.abs(moving.time - from) > .03f) return this
    val others = keyframes.filterNot { it == moving }.sortedBy { it.time }
    val lower = (others.lastOrNull { it.time < moving.time }?.time ?: 0f).let { if (it == 0f) 0f else it + .005f }
    val upper = (others.firstOrNull { it.time > moving.time }?.time ?: 1f).let { if (it == 1f) 1f else it - .005f }
    val adjusted = target.coerceIn(lower, upper.coerceAtLeast(lower))
    return copy(keyframes = (others + moving.copy(time = adjusted)).sortedBy { it.time })
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11, 13, 20)
        window.navigationBarColor = android.graphics.Color.rgb(11, 13, 20)
        setContent { MotionFlowApp() }
    }
}

@Composable
private fun MotionFlowApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var editor by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var projectName by remember { mutableStateOf("Untitled Motion") }
    var layers by remember { mutableStateOf(listOf(MotionLayer(1, "Shape 01", "Shape"))) }
    var selectedId by remember { mutableIntStateOf(1) }
    var nextId by remember { mutableIntStateOf(2) }
    var playhead by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(false) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val layer = MotionLayer(nextId, "Image $nextId", "Image", mediaUri = uri.toString())
            nextId++; layers = layers + layer; selectedId = layer.id
        }
    }
    LaunchedEffect(playing) {
        var previous = 0L
        while (playing) withFrameNanos { now ->
            if (previous != 0L) {
                playhead += (now - previous) / 5_000_000_000f
                if (playhead >= 1f) { playhead = 0f; playing = false }
            }
            previous = now
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(background = bg, surface = panel, primary = violet, secondary = cyan)) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            when {
                about -> AboutScreen { about = false }
                !editor -> HomeScreen(
                    onNew = {
                        projectName = "Untitled Motion"
                        layers = listOf(MotionLayer(1, "Shape 01", "Shape"))
                        selectedId = 1; nextId = 2; editor = true
                    },
                    onAbout = { about = true },
                    onOpen = { filename ->
                        runCatching {
                            val root = JSONObject(File(context.filesDir, filename).readText())
                            projectName = root.optString("name", "Untitled Motion")
                            val array = root.getJSONArray("layers")
                            layers = (0 until array.length()).map { i ->
                                val o = array.getJSONObject(i)
                                MotionLayer(o.getInt("id"), o.getString("title"), o.getString("kind"),
                                    o.optDouble("x", .5).toFloat(), o.optDouble("y", .5).toFloat(),
                                    o.optDouble("endX", .78).toFloat(), o.optDouble("endY", .35).toFloat(),
                                    o.optDouble("scale", 1.0).toFloat(), o.optDouble("endScale", 1.25).toFloat(),
                                    o.optDouble("rotation", 0.0).toFloat(), o.optDouble("endRotation", 18.0).toFloat(),
                                    o.optDouble("opacity", 1.0).toFloat(), o.optDouble("endOpacity", 1.0).toFloat(),
                                    o.optLong("color", 0xFF9B82FF),
                                    (0 until (o.optJSONArray("keyframes")?.length() ?: 0)).map { k ->
                                        val f = o.getJSONArray("keyframes").getJSONObject(k)
                                        MotionKeyframe(f.optDouble("time", 0.0).toFloat(), f.optDouble("x", .5).toFloat(),
                                            f.optDouble("y", .5).toFloat(), f.optDouble("scale", 1.0).toFloat(),
                                            f.optDouble("rotation", 0.0).toFloat(), f.optDouble("opacity", 1.0).toFloat(),
                                            f.optString("easing", "Linear"))
                                    },
                                    o.optString("mediaUri", "").takeIf { it.isNotBlank() },
                                    o.optBoolean("visible", true),
                                    o.optDouble("startTime", 0.0).toFloat(),
                                    o.optDouble("endTime", 1.0).toFloat(),
                                    o.optString("textContent", o.getString("title")),
                                    o.optDouble("fontSize", 26.0).toFloat(),
                                    o.optString("textAlign", "Center"))
                            }
                            selectedId = layers.firstOrNull()?.id ?: -1
                            nextId = (layers.maxOfOrNull { it.id } ?: 0) + 1
                            editor = true
                        }
                    }
                )
                else -> {
                    val active = layers.firstOrNull { it.id == selectedId }
                    EditorScreen(
                        projectName, layers, selectedId, active, playhead, playing,
                        onBack = { playing = false; editor = false },
                        onPlay = { playing = !playing },
                        onSeek = { playhead = it },
                        onSelect = { selectedId = it },
                        onImportImage = { imagePicker.launch(arrayOf("image/*")) },
                        onAdd = { kind ->
                            val layer = MotionLayer(nextId, kind + " " + nextId, kind,
                                color = if (kind == "Text") 0xFF55D6E8 else 0xFF9B82FF)
                            nextId++; layers = layers + layer; selectedId = layer.id
                        },
                        onChange = { updated -> layers = layers.map { if (it.id == updated.id) updated else it } },
                        onAddKeyframe = { id -> layers = layers.map { if (it.id == id) it.putKeyframe(playhead) else it } },
                        onRemoveKeyframe = { id -> layers = layers.map { if (it.id == id) it.removeKeyframe(playhead) else it } },
                        onMoveKeyframe = { id, from, to -> layers = layers.map { if (it.id == id) it.moveKeyframe(from, to) else it } },
                        onMoveLayer = { id, direction ->
                            val index = layers.indexOfFirst { it.id == id }
                            val target = (index + direction).coerceIn(0, layers.lastIndex)
                            if (index >= 0 && target != index) {
                                layers = layers.toMutableList().apply { add(target, removeAt(index)) }
                            }
                        },
                        onDelete = { id -> layers = layers.filterNot { it.id == id }; selectedId = layers.firstOrNull()?.id ?: -1 },
                        onSave = {
                            val root = JSONObject().put("name", projectName)
                            val array = JSONArray()
                            layers.forEach { l ->
                                array.put(JSONObject().put("id", l.id).put("title", l.title).put("kind", l.kind)
                                    .put("x", l.x).put("y", l.y).put("endX", l.endX).put("endY", l.endY)
                                    .put("scale", l.scale).put("endScale", l.endScale).put("rotation", l.rotation)
                                    .put("endRotation", l.endRotation).put("opacity", l.opacity)
                                    .put("endOpacity", l.endOpacity).put("color", l.color)
                                    .put("mediaUri", l.mediaUri ?: "").put("visible", l.visible)
                                    .put("startTime", l.startTime).put("endTime", l.endTime)
                                    .put("textContent", l.textContent).put("fontSize", l.fontSize).put("textAlign", l.textAlign)
                                    .put("keyframes", JSONArray().apply {
                                        l.keyframes.forEach { f -> put(JSONObject().put("time", f.time).put("x", f.x).put("y", f.y)
                                            .put("scale", f.scale).put("rotation", f.rotation).put("opacity", f.opacity).put("easing", f.easing)) }
                                    }))
                            }
                            root.put("layers", array)
                            val safeName = projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")
                            File(context.filesDir, safeName + ".motion").writeText(root.toString())
                        },
                        onExport = {
                            runCatching {
                                val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
                                val canvas = NativeCanvas(bitmap)
                                canvas.drawColor(android.graphics.Color.rgb(11, 13, 20))
                                layers.filter { it.visible && playhead >= it.startTime && playhead <= it.endTime }.forEach { l ->
                                    val v = l.sample(playhead)
                                    val x = v.x * 1080
                                    val y = v.y * 1920
                                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                        color = l.color.toInt()
                                        alpha = (255 * v.opacity).roundToInt()
                                        textSize = 78f * v.scale
                                    }
                                    val saveCount = canvas.save()
                                    canvas.rotate(v.rotation, x, y)
                                    if (l.kind == "Text") {
                                        p.textSize = l.fontSize * 3f * v.scale
                                        p.textAlign = when (l.textAlign) { "Left" -> Paint.Align.LEFT; "Right" -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                                        canvas.drawText(l.textContent, x, y, p)
                                    }
                                    else if (l.kind == "Image" && l.mediaUri != null) {
                                        val bitmap = runCatching { context.contentResolver.openInputStream(Uri.parse(l.mediaUri))?.use { BitmapFactory.decodeStream(it) } }.getOrNull()
                                        if (bitmap != null) {
                                            val w = 320f * v.scale
                                            val h = w * bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)
                                            canvas.drawBitmap(bitmap, null, RectF(x-w/2, y-h/2, x+w/2, y+h/2), p)
                                            bitmap.recycle()
                                        }
                                    } else if (l.kind == "Circle") canvas.drawCircle(x, y, 100f * v.scale, p)
                                    else canvas.drawRoundRect(x - 100 * v.scale, y - 100 * v.scale, x + 100 * v.scale, y + 100 * v.scale, 30f, 30f, p)
                                    canvas.restoreToCount(saveCount)
                                }
                                val folder = File(context.getExternalFilesDir(null), "MotionFlow").apply { mkdirs() }
                                File(folder, "Frame_" + System.currentTimeMillis() + ".png").outputStream().use {
                                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(onNew: () -> Unit, onAbout: () -> Unit, onOpen: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var projects by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) { projects = context.filesDir.listFiles()?.filter { it.extension == "motion" }?.map { it.name } ?: emptyList() }
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(Brush.linearGradient(listOf(violet, cyan)), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Timeline, null, tint = bg)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("MotionFlow", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("MOTION DESIGN STUDIO", fontSize = 9.sp, color = muted, letterSpacing = 2.sp)
            }
            IconButton(onClick = onAbout) { Icon(Icons.Default.Info, null, tint = muted) }
        }
        Spacer(Modifier.height(40.dp))
        Text("CREATE", color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Text("Bring ideas\nto motion.", fontSize = 36.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp)
        Spacer(Modifier.height(22.dp))
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("New project", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(30.dp))
        Text("RECENT PROJECTS", fontSize = 11.sp, color = muted, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(12.dp))
        if (projects.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(panel, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Movie, null, tint = muted, modifier = Modifier.size(38.dp))
                    Text("No projects yet", color = muted)
                    Text("Your creations will appear here.", color = muted, fontSize = 12.sp)
                }
            }
        } else projects.forEach { file ->
            Card(onClick = { onOpen(file) }, colors = CardDefaults.cardColors(containerColor = panel), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Movie, null, tint = violet); Spacer(Modifier.width(12.dp)); Text(file.removeSuffix(".motion"))
                }
            }
        }
        Text("A focused workspace for motion creators.", color = muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun EditorScreen(
    name: String, layers: List<MotionLayer>, selectedId: Int, active: MotionLayer?, time: Float, playing: Boolean,
    onBack: () -> Unit, onPlay: () -> Unit, onSeek: (Float) -> Unit, onSelect: (Int) -> Unit,
    onAdd: (String) -> Unit, onImportImage: () -> Unit, onChange: (MotionLayer) -> Unit, onDelete: (Int) -> Unit,
    onAddKeyframe: (Int) -> Unit, onRemoveKeyframe: (Int) -> Unit,
    onMoveKeyframe: (Int, Float, Float) -> Unit, onMoveLayer: (Int, Int) -> Unit,
    onSave: () -> Unit, onExport: () -> Unit
 ) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageBitmaps = remember(layers.map { it.mediaUri }) {
        layers.mapNotNull { layer ->
            layer.mediaUri?.let { uri ->
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }
                }.getOrNull()?.let { uri to it }
            }
        }.toMap()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
            Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.SemiBold); Text("1080 × 1920  •  30 FPS", fontSize = 9.sp, color = muted) }
            IconButton(onClick = onSave) { Icon(Icons.Default.Save, null, tint = cyan) }
            IconButton(onClick = onExport) { Icon(Icons.Default.IosShare, null, tint = violet) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 30.dp, vertical = 8.dp).background(Color(0xFF070910), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Text(
                "DRAG TO MOVE",
                color = Color.White.copy(alpha = .28f),
                fontSize = 8.sp,
                letterSpacing = 1.5.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
            )
            Canvas(
                Modifier.fillMaxSize().pointerInput(selectedId, time) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val layer = active ?: return@detectDragGestures
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val height = size.height.toFloat().coerceAtLeast(1f)
                        onChange(layer.editAt(time) { frame ->
                            frame.copy(
                                x = (frame.x + dragAmount.x / width).coerceIn(0f, 1f),
                                y = (frame.y + dragAmount.y / height).coerceIn(0f, 1f)
                            )
                        })
                    }
                }
            ) {
                drawRect(Color(0xFF101522))
                for (i in 1..7) drawLine(Color(0xFF20283A), Offset(size.width * i / 8, 0f), Offset(size.width * i / 8, size.height), 1f)
                layers.filter { it.visible && time >= it.startTime && time <= it.endTime }.forEach { l ->
                    val v = l.sample(time)
                    val x = v.x * size.width
                    val y = v.y * size.height
                    val s = v.scale
                    val a = v.opacity
                    rotate(degrees = v.rotation, pivot = Offset(x, y)) {
                        if (l.kind == "Text") {
                            drawContext.canvas.nativeCanvas.drawText(l.textContent, x, y, Paint(3).apply {
                                color = l.color.toInt(); textSize = l.fontSize * v.scale
                                textAlign = when (l.textAlign) { "Left" -> Paint.Align.LEFT; "Right" -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                                alpha = (v.opacity * 255).roundToInt()
                            })
                        } else if (l.kind == "Image" && l.mediaUri != null) {
                            val bitmap = imageBitmaps[l.mediaUri]
                            if (bitmap != null) {
                                val w = 100f * v.scale
                                val h = w * bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)
                                drawContext.canvas.nativeCanvas.drawBitmap(bitmap, null, RectF(x-w/2, y-h/2, x+w/2, y+h/2), Paint(3).apply { alpha = (v.opacity*255).roundToInt() })
                            }
                        } else if (l.kind == "Circle") {
                            drawCircle(Color(l.color).copy(alpha = v.opacity), radius = 34 * v.scale, center = Offset(x, y))
                        } else drawRoundRect(Color(l.color).copy(alpha = v.opacity), Offset(x - 34 * v.scale, y - 34 * v.scale), androidx.compose.ui.geometry.Size(68 * v.scale, 68 * v.scale), androidx.compose.ui.geometry.CornerRadius(12f))
                    }
                    if (l.id == selectedId) drawRoundRect(cyan, Offset(x - 45 * s, y - 45 * s), androidx.compose.ui.geometry.Size(90 * s, 90 * s), androidx.compose.ui.geometry.CornerRadius(5f), style = Stroke(2f))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("00:" + (time * 5).toInt().toString().padStart(2, '0'), fontSize = 11.sp, color = cyan)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { onSeek(0f) }) { Icon(Icons.Default.SkipPrevious, null, tint = muted) }
            IconButton(onClick = onPlay) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = violet, modifier = Modifier.size(32.dp)) }
            IconButton(onClick = { onSeek(1f) }) { Icon(Icons.Default.SkipNext, null, tint = muted) }
            Spacer(Modifier.weight(1f)); Text("5.0s", fontSize = 11.sp, color = muted)
        }
        Slider(value = time, onValueChange = onSeek, modifier = Modifier.padding(horizontal = 14.dp).height(28.dp), colors = SliderDefaults.colors(thumbColor = cyan, activeTrackColor = violet))
        Column(Modifier.fillMaxWidth().background(panel).padding(top = 8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Text", "Rectangle", "Circle").forEach { type ->
                    OutlinedButton(onClick = { onAdd(type) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(14.dp)); Text(type, fontSize = 11.sp)
                    }
                }
                OutlinedButton(onClick = onImportImage, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                    Icon(Icons.Default.Image, null, Modifier.size(14.dp)); Text("Image", fontSize = 11.sp)
                }
                OutlinedButton(onClick = { active?.let { onAddKeyframe(it.id) } }, enabled = active != null, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                    Icon(Icons.Default.Add, null, Modifier.size(14.dp)); Text("Keyframe", fontSize = 11.sp)
                }
                OutlinedButton(onClick = { active?.let { onRemoveKeyframe(it.id) } }, enabled = active?.keyframes?.isNotEmpty() == true, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                    Icon(Icons.Default.Remove, null, Modifier.size(14.dp)); Text("Remove key", fontSize = 11.sp)
                }
                OutlinedButton(onClick = { onDelete(selectedId) }, enabled = active != null, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                    Icon(Icons.Default.Delete, null, Modifier.size(14.dp)); Text("Delete", fontSize = 11.sp)
                }
            }
            Text("TIMELINE · 5 SECONDS", fontSize = 10.sp, color = muted, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp))
            layers.forEach { l ->
                Row(Modifier.fillMaxWidth().height(39.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(l.title, Modifier.width(85.dp), fontSize = 10.sp, color = if (l.id == selectedId) cyan else Color.White, maxLines = 1)
                    BoxWithConstraints(
                        Modifier.weight(1f).height(25.dp)
                            .background(Color(0xFF292442), RoundedCornerShape(5.dp))
                            .border(1.dp, if (l.id == selectedId) violet else Color.Transparent, RoundedCornerShape(5.dp))
                            .pointerInput(l.id) {
                                detectTapGestures { point ->
                                    onSelect(l.id)
                                    if (size.width > 0) onSeek((point.x / size.width).coerceIn(0f, 1f))
                                }
                            }
                            .pointerInput(l.id) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    onSelect(l.id)
                                    if (size.width > 0) onSeek((change.position.x / size.width).coerceIn(0f, 1f))
                                }
                            }
                    ) {
                        Box(
                            Modifier.fillMaxHeight()
                                .offset(x = maxWidth * l.startTime)
                                .width(maxWidth * (l.endTime - l.startTime))
                                .background(Color(0xFF51427D).copy(alpha = .65f), RoundedCornerShape(4.dp))
                        )
                        Box(Modifier.fillMaxHeight().width(1.dp).offset(x = (maxWidth * time).coerceAtMost(maxWidth - 1.dp)).background(cyan))
                        if (l.keyframes.isEmpty()) {
                            Text("◆", color = violet, fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 3.dp))
                            Text("◆", color = cyan, fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 3.dp))
                        } else l.keyframes.forEach { f ->
                            Text("◆", color = cyan, fontSize = 10.sp,
                                modifier = Modifier
                                    .offset(x = (maxWidth * f.time - 5.dp).coerceIn(0.dp, (maxWidth - 10.dp).coerceAtLeast(0.dp)))
                                    .align(Alignment.CenterStart)
                                    .pointerInput(l.id, f.time, maxWidth) {
                                        var dragPx = 0f
                                        detectDragGestures(
                                            onDragStart = { dragPx = 0f },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragPx += amount.x
                                                val trackPx = with(this) { maxWidth.toPx() }.coerceAtLeast(1f)
                                                onMoveKeyframe(l.id, f.time, (f.time + dragPx / trackPx).coerceIn(0f, 1f))
                                            }
                                        )
                                    })
                        }
                    }
                    IconButton(onClick = { onChange(l.copy(visible = !l.visible)) }, modifier = Modifier.size(28.dp)) {
                        Icon(if (l.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff, null, tint = if (l.visible) muted else Color.DarkGray, modifier = Modifier.size(15.dp))
                    }
                    IconButton(onClick = { onMoveLayer(l.id, -1) }, modifier = Modifier.size(25.dp), enabled = layers.indexOf(l) > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, null, tint = muted, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = { onMoveLayer(l.id, 1) }, modifier = Modifier.size(25.dp), enabled = layers.indexOf(l) < layers.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, null, tint = muted, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = { onSelect(l.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(if (l.id == selectedId) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked, null, tint = cyan, modifier = Modifier.size(15.dp))
                    }
                }
            }
            Divider(color = Color(0xFF252B3A))
            if (active != null) Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                if (active.kind == "Text") {
                    Text("TYPOGRAPHY", fontSize = 10.sp, color = cyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = active.textContent,
                        onValueChange = { value -> onChange(active.copy(textContent = value)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Text content") },
                        singleLine = true
                    )
                    Property("Font size", active.fontSize, 8f, 120f) { v -> onChange(active.copy(fontSize = v)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Align", fontSize = 10.sp, color = muted)
                        listOf("Left", "Center", "Right").forEach { alignment ->
                            FilterChip(selected = active.textAlign == alignment, onClick = { onChange(active.copy(textAlign = alignment)) }, label = { Text(alignment, fontSize = 10.sp) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Color", fontSize = 10.sp, color = muted)
                        listOf(0xFFFFFFFF, 0xFF55D6E8, 0xFF9B82FF, 0xFFFFB86B, 0xFFFF6B8A, 0xFF9BE28C).forEach { swatch ->
                            Box(
                                Modifier.size(27.dp)
                                    .background(Color(swatch), RoundedCornerShape(50))
                                    .border(if (active.color == swatch) 2.dp else 0.dp, Color.White, RoundedCornerShape(50))
                                    .clickable { onChange(active.copy(color = swatch)) }
                            )
                        }
                    }
                }
                Text("TRANSFORM", fontSize = 10.sp, color = cyan, fontWeight = FontWeight.Bold)
                val current = active.sample(time)
                Text("KEYFRAMES  ${active.keyframes.size}  ·  ${current.easing}", fontSize = 9.sp, color = muted)
                Property("Position X", current.x, 0f, 1f) { v -> onChange(active.editAt(time) { it.copy(x = v) }) }
                Property("Position Y", current.y, 0f, 1f) { v -> onChange(active.editAt(time) { it.copy(y = v) }) }
                Property("Scale", current.scale, .1f, 3f) { v -> onChange(active.editAt(time) { it.copy(scale = v) }) }
                Property("Rotation", current.rotation, -180f, 180f) { v -> onChange(active.editAt(time) { it.copy(rotation = v) }) }
                Property("Opacity", current.opacity, 0f, 1f) { v -> onChange(active.editAt(time) { it.copy(opacity = v) }) }
                Text("LAYER DURATION", fontSize = 10.sp, color = cyan, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                Property("In point", active.startTime, 0f, (active.endTime - .01f).coerceAtLeast(.01f)) { v ->
                    onChange(active.copy(startTime = v.coerceAtMost(active.endTime - .01f)))
                }
                Property("Out point", active.endTime, (active.startTime + .01f).coerceAtMost(.99f), 1f) { v ->
                    onChange(active.copy(endTime = v.coerceAtLeast(active.startTime + .01f)))
                }
                var easingMenu by remember(active.id) { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { easingMenu = true }) { Text("Easing: ${current.easing}") }
                    DropdownMenu(expanded = easingMenu, onDismissRequest = { easingMenu = false }) {
                        listOf("Linear", "Ease In", "Ease Out", "Ease In Out", "Smooth", "Back").forEach { mode ->
                            DropdownMenuItem(text = { Text(mode) }, onClick = {
                                val frame = active.keyframes.minByOrNull { kotlin.math.abs(it.time - time) }
                                if (frame != null && kotlin.math.abs(frame.time - time) < .025f) {
                                    onChange(active.copy(keyframes = active.keyframes.map { if (it.time == frame.time) it.copy(easing = mode) else it }))
                                }
                                easingMenu = false
                            })
                        }
                    }
                }
            } else Text("Select a layer to edit.", color = muted, fontSize = 11.sp, modifier = Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun Property(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(75.dp), fontSize = 10.sp, color = muted)
        Slider(value = value.coerceIn(min, max), onValueChange = onChange, valueRange = min..max, modifier = Modifier.weight(1f).height(25.dp), colors = SliderDefaults.colors(thumbColor = cyan, activeTrackColor = violet))
        Text("%.2f".format(value), Modifier.width(38.dp), fontSize = 9.sp)
    }
}

@Composable
private fun AboutScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
        Box(Modifier.size(70.dp).background(Brush.linearGradient(listOf(violet, cyan)), RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Timeline, null, tint = bg, modifier = Modifier.size(38.dp))
        }
        Text("MotionFlow", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("Animate anything. Create anywhere.", color = cyan)
        Text("A mobile-first motion design workspace for precise control over animated layers, timing and visual movement.", color = muted)
        Text("VERSION  1.0.0", color = muted); Text("DEVELOPER  Piizx", color = muted)
        Text("Built with Kotlin & Jetpack Compose.", fontSize = 11.sp, color = muted)
    }
}
