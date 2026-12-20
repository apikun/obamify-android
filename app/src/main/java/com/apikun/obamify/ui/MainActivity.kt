package com.apikun.obamify.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apikun.obamify.core.Preset
import com.apikun.obamify.engine.ImageUtils
import com.apikun.obamify.engine.ObamifyEngine
import com.apikun.obamify.ui.theme.ObamifyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ObamifyTheme {
                ObamifyRoot()
            }
        }
    }
}

@Composable
fun ObamifyRoot() {
    val context = LocalContext.current
    val engine = remember { ObamifyEngine(context.applicationContext) }

    DisposableEffect(Unit) {
        engine.init()
        onDispose { engine.close() }
    }

    // vsync-paced simulation loop (the app's heartbeat, like eframe's update())
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            engine.stepFrame()
        }
    }

    val pickSource = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bmp = ImageUtils.loadBitmapFromUri(context, uri)
            if (bmp != null) {
                engine.applySourceImage(ImageUtils.bitmapToRawImage(bmp))
            } else {
                engine.errorMessage = "failed to load image"
            }
        }
    }

    val pickTarget = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bmp = ImageUtils.loadBitmapFromUri(context, uri)
            if (bmp != null) {
                engine.applyTargetImage(ImageUtils.bitmapToRawImage(bmp))
            } else {
                engine.errorMessage = "failed to load image"
            }
        }
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            TopBar(engine)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                ObamifyCanvas(engine, Modifier.fillMaxSize())
            }
            if (engine.mode == ObamifyEngine.Mode.TRANSFORM) {
                TransformControls(engine)
            } else {
                DrawControls(engine)
            }
        }
    }

    GenerateSheet(
        engine,
        pickSource = {
            pickSource.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        pickTarget = {
            pickTarget.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
    )
    ObamifyDialogs(engine)
}

@Composable
fun TopBar(engine: ObamifyEngine) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "obamify",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                "revolutionary technology that turns any image into obama",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        FilterChip(
            selected = engine.mode == ObamifyEngine.Mode.TRANSFORM,
            onClick = {
                if (engine.mode != ObamifyEngine.Mode.TRANSFORM) engine.exitDrawMode()
            },
            label = { Text("Transform") }
        )
        Spacer(Modifier.width(8.dp))
        FilterChip(
            selected = engine.mode == ObamifyEngine.Mode.DRAW,
            onClick = {
                if (engine.mode != ObamifyEngine.Mode.DRAW) engine.enterDrawMode()
            },
            label = { Text("Draw") }
        )
    }
}

/**
 * The central square render: sim seeds drawn as cells, or the generation
 * preview image while processing — port of the egui central panel.
 */
@Composable
fun ObamifyCanvas(engine: ObamifyEngine, modifier: Modifier) {
    Box(modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        val frameTick = engine.frameTick
        val preview = engine.previewImage
        val previewBitmap = remember(preview) {
            preview?.let { ImageUtils.rawImageToBitmap(it).asImageBitmap() }
        }
        Box(
            Modifier
                .fillMaxHeight()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF0A0D12))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
                .then(
                    if (engine.mode == ObamifyEngine.Mode.DRAW) {
                        Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                fun toSim(x: Float, y: Float): Offset = Offset(
                                    x / size.width * ObamifyEngine.RENDER_SIZE,
                                    y / size.height * ObamifyEngine.RENDER_SIZE,
                                )
                                val first = toSim(down.position.x, down.position.y)
                                engine.paintDrawStroke(first.x, first.y, null, 0f, true)
                                var last = first
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: break
                                    if (!change.pressed) break
                                    val p = toSim(change.position.x, change.position.y)
                                    engine.paintDrawStroke(p.x, p.y, last.x, last.y, false)
                                    last = p
                                    change.consume()
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            Canvas(Modifier.fillMaxSize()) {
                @Suppress("UNUSED_EXPRESSION")
                frameTick // subscribe to the frame loop
                if (previewBitmap != null) {
                    drawImage(
                        previewBitmap,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        filterQuality = FilterQuality.None,
                    )
                } else {
                    drawSeeds(engine)
                }
            }
        }
    }
}

private fun DrawScope.drawSeeds(engine: ObamifyEngine) {
    val grid = engine.gridSize
    if (grid == 0) return
    val n = grid * grid
    val seeds = engine.seeds
    val colors = engine.colors
    if (seeds.size < 2 * n) return
    val scale = size.width / ObamifyEngine.RENDER_SIZE
    val cell = ObamifyEngine.RENDER_SIZE / grid.toFloat() * scale
    val side = cell + 0.6f
    for (i in 0 until n) {
        val x = seeds[2 * i] * scale
        val y = seeds[2 * i + 1] * scale
        drawRect(
            Color(colors[i]),
            topLeft = Offset(x, y),
            size = Size(side, side),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TransformControls(engine: ObamifyEngine) {
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 16.dp)) {
        // preset chips — tap to select, long-press to delete (when allowed)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            engine.presets.forEachIndexed { index, preset ->
                PresetChip(
                    preset = preset,
                    selected = index == engine.currentPreset,
                    onSelect = { engine.selectPreset(index) },
                    onLongPress = { engine.deletePreset(index) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        // control row
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { engine.playTransformation() },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("play transformation", maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            Text("reverse", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(6.dp))
            Switch(checked = engine.reverse, onCheckedChange = { engine.updateReverse(it) })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryActionButton(
                text = if (engine.reverse) "save reverse gif" else "save gif",
                onClick = { engine.startGifRecording() },
                modifier = Modifier.weight(1f),
                enabled = engine.gifStatus == ObamifyEngine.GifStatus.None,
            )
            SecondaryActionButton(
                text = "share png",
                onClick = {
                    val file = engine.exportPng(context)
                    if (file != null) engine.shareFile(context, file, "image/png")
                },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        PrimaryPulseButton(
            text = "obamify new image",
            pulse = !engine.hasObamifiedOnce,
            onClick = { engine.openGenerateSheet() },
        )
        Spacer(Modifier.height(10.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PresetChip(preset: Preset, selected: Boolean, onSelect: () -> Unit, onLongPress: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                RoundedCornerShape(12.dp)
            )
            .combinedClickable(onClick = onSelect, onLongClick = onLongPress)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            if (preset.name.length > 13) preset.name.take(10) + "…" else preset.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun SecondaryActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Text(text, maxLines = 1)
    }
}

@Composable
fun PrimaryPulseButton(text: String, pulse: Boolean, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val glow by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "glow",
    )
    val borderColor = if (pulse) {
        MaterialTheme.colorScheme.primary.copy(alpha = glow)
    } else {
        MaterialTheme.colorScheme.primary
    }
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, borderColor, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = Color.White,
        ),
    ) {
        Text(text, fontSize = 16.sp, modifier = Modifier.padding(vertical = 4.dp))
    }
}
