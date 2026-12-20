package com.apikun.obamify.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.apikun.obamify.engine.ObamifyEngine

/** Draw-mode bottom bar: reset, color swatches (first = eraser). */
@Composable
fun DrawControls(engine: ObamifyEngine) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            "paint strokes — pixels continuously re-obamify toward the target",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            SecondaryActionButton(
                text = "reset",
                onClick = { engine.resetDraw() },
                modifier = Modifier.weight(1f),
            )
            ObamifyEngine.DRAW_COLORS.forEachIndexed { i, argb ->
                val selected = engine.drawColorIndex == i
                Box(
                    Modifier
                        .size(if (selected) 36.dp else 30.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                        .clickable { engine.applyDrawColor(i) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (engine.drawColorIndex == 0) "black = thick blend-eraser" else "tip: keep strokes connected — same-stroke pixels flock together",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
    }
}
