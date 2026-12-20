package com.apikun.obamify.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.apikun.obamify.core.CropScale
import com.apikun.obamify.core.ImageBlend
import com.apikun.obamify.core.RawImage
import com.apikun.obamify.engine.ImageUtils
import com.apikun.obamify.engine.ObamifyEngine

/**
 * Port of the "obamification settings" window: name, source/target crop
 * controls with overlap preview, and advanced settings (resolution,
 * proximity importance, algorithm).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenerateSheet(engine: ObamifyEngine, pickSource: () -> Unit, pickTarget: () -> Unit) {
    if (!engine.showGenerateSheet) return
    val tick = engine.configTick

    ModalBottomSheet(
        onDismissRequest = { engine.closeGenerateSheet() },
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                "obamification settings",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = engine.configuringSettings?.name ?: "",
                onValueChange = {
                    engine.configuringSettings?.name = it
                    engine.bumpConfigTick()
                },
                label = { Text("name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.height(16.dp))

            val settings = engine.configuringSettings
            if (settings != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CropCard(
                        title = "source",
                        image = engine.configuringSource,
                        crop = settings.sourceCropScale,
                        onChange = pickSource,
                        onCrop = { engine.configuringSettings?.sourceCropScale = it; engine.bumpConfigTick() },
                        modifier = Modifier.weight(1f),
                        tick = tick,
                    )
                    CropCard(
                        title = "target",
                        image = settings.getRawTarget(),
                        crop = settings.targetCropScale,
                        onChange = pickTarget,
                        onCrop = { engine.configuringSettings?.targetCropScale = it; engine.bumpConfigTick() },
                        modifier = Modifier.weight(1f),
                        tick = tick,
                    )
                }

                // overlap preview (align eyes between the faces)
                val src = engine.configuringSource
                if (src != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "overlap preview — tip: make the eyes overlap",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    val overlap = remember(src, settings.targetCropScale, settings.sourceCropScale, tick) {
                        runCatching {
                            val s = settings.sourceCropScale.apply(src, 96)
                            val t = settings.targetCropScale.apply(settings.getRawTarget(), 96)
                            if (s.width == t.width) ImageBlend.blendOverlap(s, t, 0.5f) else null
                        }.getOrNull()
                    }
                    if (overlap != null) {
                        Image(
                            bitmap = remember(overlap) { ImageUtils.rawImageToBitmap(overlap).asImageBitmap() },
                            contentDescription = "overlap preview",
                            modifier = Modifier
                                .fillMaxWidth(0.5f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
                            filterQuality = FilterQuality.None,
                        )
                    }
                    if (settings.customTarget != null) {
                        TextButton(onClick = { engine.resetConfiguringTarget() }) {
                            Text("reset target to obama")
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                AdvancedSettings(engine, settings)
                Spacer(Modifier.height(16.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { engine.startFromSheet() },
                        enabled = engine.configuringSource != null,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("start!", modifier = Modifier.padding(vertical = 4.dp))
                    }
                    OutlinedButton(
                        onClick = { engine.closeGenerateSheet() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("cancel")
                    }
                }
            } else {
                EmptySourcePlaceholder(pickSource)
            }
        }
    }
}

@Composable
private fun EmptySourcePlaceholder(pickSource: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = pickSource)
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "choose an image to obamify",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "tap to pick from your gallery",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun CropCard(
    title: String,
    image: RawImage?,
    crop: CropScale,
    onChange: () -> Unit,
    onCrop: (CropScale) -> Unit,
    modifier: Modifier = Modifier,
    tick: Int = 0,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        if (image == null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Text("no image", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            @Suppress("UNUSED_EXPRESSION")
            tick
            val preview = remember(image, crop, tick) {
                runCatching { crop.apply(image, 110) }.getOrNull()
            }
            if (preview != null) {
                Image(
                    bitmap = remember(preview) { ImageUtils.rawImageToBitmap(preview).asImageBitmap() },
                    contentDescription = "$title preview",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.FillBounds,
                    filterQuality = FilterQuality.None,
                )
            }
        }
        TextButton(onClick = onChange) {
            Text("change $title image", maxLines = 1)
        }
        SliderLabel("zoom")
        Slider(
            value = crop.scale,
            onValueChange = { onCrop(crop.copy(scale = it)) },
            valueRange = 1f..5f,
        )
        SliderLabel("x-off.")
        Slider(
            value = crop.x,
            onValueChange = { onCrop(crop.copy(x = it)) },
            valueRange = -1f..1f,
        )
        SliderLabel("y-off.")
        Slider(
            value = crop.y,
            onValueChange = { onCrop(crop.copy(y = it)) },
            valueRange = -1f..1f,
        )
    }
}

@Composable
private fun SliderLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun AdvancedSettings(engine: ObamifyEngine, settings: com.apikun.obamify.core.GenerationSettings) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp)
    ) {
        Text(
            if (open) "advanced settings ˄" else "advanced settings ˅",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
        )
        if (open) {
            Spacer(Modifier.height(12.dp))
            SliderLabel("resolution  ${settings.sidelen}")
            Slider(
                value = settings.sidelen.toFloat(),
                onValueChange = {
                    settings.sidelen = (it.toInt() / 8 * 8).coerceIn(64, 256)
                    engine.bumpConfigTick()
                },
                valueRange = 64f..256f,
                steps = 23,
            )
            Spacer(Modifier.height(4.dp))
            SliderLabel("proximity importance  ${settings.proximityImportance}")
            Slider(
                value = settings.proximityImportance.toFloat(),
                onValueChange = {
                    settings.proximityImportance = it.toLong()
                    engine.bumpConfigTick()
                },
                valueRange = 0f..50f,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "algorithm",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.algorithm == com.apikun.obamify.core.Algorithm.GENETIC,
                    onClick = { settings.algorithm = com.apikun.obamify.core.Algorithm.GENETIC; engine.bumpConfigTick() },
                    label = { Text("fast") }
                )
                FilterChip(
                    selected = settings.algorithm == com.apikun.obamify.core.Algorithm.OPTIMAL,
                    onClick = { settings.algorithm = com.apikun.obamify.core.Algorithm.OPTIMAL; engine.bumpConfigTick() },
                    label = { Text("optimal (slow)") }
                )
            }
            Text(
                "optimal finds the mathematically best assignment but is extremely slow above ~64px",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
