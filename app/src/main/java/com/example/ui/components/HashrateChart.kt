package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.model.HashrateSample
import com.example.service.formatHashrateCompact
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary

@Composable
fun HashrateChart(
    samples: List<HashrateSample>,
    accentColor: Color,
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    val peak = samples.maxOfOrNull { it.hashesPerSec } ?: 0.0

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ObsidianBg.copy(alpha = 0.72f))
            .border(1.dp, ObsidianBorder.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        if (samples.size < 2) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (isRunning) "Sampling real-time worker hashrate..." else "Start node to stream live hashrate telemetry",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted
                )
            }
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val topPad = 12f
                val bottomPad = 8f
                val usableH = (h - topPad - bottomPad).coerceAtLeast(1f)
                val maxVal = peak.coerceAtLeast(10.0) * 1.15

                // Horizontal reference grid lines
                val gridColor = Color(0xFF1F2D42)
                for (i in 0..3) {
                    val y = topPad + (usableH / 3f) * i
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.5f
                    )
                }

                val stepX = w / (samples.size - 1).coerceAtLeast(1)
                val points = samples.mapIndexed { idx, s ->
                    val ratio = (s.hashesPerSec / maxVal).toFloat().coerceIn(0f, 1f)
                    Offset(
                        x = idx * stepX,
                        y = topPad + usableH * (1f - ratio)
                    )
                }

                val linePath = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        val prev = points[i - 1]
                        val curr = points[i]
                        val midX = (prev.x + curr.x) / 2f
                        cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                    }
                }

                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(points.last().x, h)
                    lineTo(points.first().x, h)
                    close()
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.34f),
                            accentColor.copy(alpha = 0.02f)
                        ),
                        startY = 0f,
                        endY = h
                    )
                )

                drawPath(
                    path = linePath,
                    color = accentColor,
                    style = Stroke(
                        width = 4.5f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                // Live endpoint pulse dot
                val lastPt = points.last()
                drawCircle(
                    color = accentColor.copy(alpha = 0.28f),
                    radius = 12f,
                    center = lastPt
                )
                drawCircle(
                    color = accentColor,
                    radius = 6f,
                    center = lastPt
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopStart),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "60s TELEMETRY",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
                Text(
                    text = "PEAK ${formatHashrateCompact(peak)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
fun PerThreadLoadStrip(
    threadHashratesHs: List<Double>,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    if (threadHashratesHs.isEmpty()) return
    val maxThread = threadHashratesHs.maxOfOrNull { it }?.coerceAtLeast(1.0) ?: 1.0

    val rows = threadHashratesHs.withIndex().chunked(4)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "ACTIVE WORKER THREADS (${threadHashratesHs.size})",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
        )
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowItems.forEach { (idx, rate) ->
                    val fillFraction = (rate / maxThread).toFloat().coerceIn(0.08f, 1f)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianBg.copy(alpha = 0.7f))
                            .border(1.dp, ObsidianBorder.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "T${idx + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = formatHashrateCompact(rate),
                                style = MaterialTheme.typography.labelSmall,
                                color = accentColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(ObsidianBorder)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fillFraction)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(accentColor)
                            )
                        }
                    }
                }
            }
        }
    }
}
