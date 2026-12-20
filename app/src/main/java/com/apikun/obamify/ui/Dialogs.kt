package com.apikun.obamify.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.apikun.obamify.engine.ImageUtils
import com.apikun.obamify.engine.ObamifyEngine

/** Progress, GIF-recording and error dialogs — port of the egui modals. */
@Composable
fun ObamifyDialogs(engine: ObamifyEngine) {
    val context = LocalContext.current

    if (engine.generationActive) {
        Dialog(onDismissRequest = {}) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        engine.generationLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { engine.generationProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    engine.previewImage?.let { p ->
                        val bmp = remember(p) { ImageUtils.rawImageToBitmap(p).asImageBitmap() }
                        Image(
                            bitmap = bmp,
                            contentDescription = "live preview",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp)),
                            filterQuality = FilterQuality.None,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { engine.cancelGeneration() }) {
                            Text("cancel", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    when (val st = engine.gifStatus) {
        ObamifyEngine.GifStatus.None -> {}
        ObamifyEngine.GifStatus.Recording -> {
            Dialog(onDismissRequest = {}) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            "recording gif...",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${engine.gifCapturedFrames} frames captured",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { engine.cancelGifRecording() }) {
                                Text("cancel", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        is ObamifyEngine.GifStatus.Complete -> {
            Dialog(onDismissRequest = { engine.dismissGifDialog() }) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            "gif saved!",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        Row {
                            TextButton(onClick = { engine.shareFile(context, st.file, "image/gif") }) {
                                Text("share")
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { engine.dismissGifDialog() }) {
                                Text("close")
                            }
                        }
                    }
                }
            }
        }
        is ObamifyEngine.GifStatus.Error -> {
            Dialog(onDismissRequest = { engine.dismissGifDialog() }) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            "Error: ${st.message}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { engine.dismissGifDialog() }) {
                                Text("close")
                            }
                        }
                    }
                }
            }
        }
    }

    engine.errorMessage?.let { msg ->
        Dialog(onDismissRequest = { engine.errorMessage = null }) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { engine.errorMessage = null }) {
                            Text("close")
                        }
                    }
                }
            }
        }
    }
}
