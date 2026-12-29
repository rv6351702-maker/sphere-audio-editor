package com.sphere.audioeditor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.audio.PlaybackState
import com.sphere.audioeditor.project.TimelineMarker
import com.sphere.audioeditor.project.TimelineRegion
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.audioeditor.ui.theme.formatFramesTime
import com.sphere.dsp.AudioAnalysisSnapshot
import com.sphere.dsp.AudioInterval
import com.sphere.dsp.WaveformPyramid
import kotlin.math.max
import kotlin.math.min

@Composable
fun TransportBar(
    playbackState: PlaybackState,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onSeekStart: () -> Unit,
    onToggleLoop: () -> Unit,
    onCycleSpeed: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = SphereColors.SurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SphereColors.BorderSubtle, RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onSeekStart, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.FastRewind, contentDescription = "Rewind", tint = SphereColors.TextSecondary)
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { onPlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = Color(0xFF031018),
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onStop, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop", tint = SphereColors.TextSecondary)
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = formatFramesTime(playbackState.positionFrame, playbackState.sampleRate),
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = "/ ${formatFramesTime(playbackState.totalFrames, playbackState.sampleRate)}",
                    color = SphereColors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (playbackState.loopEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else SphereColors.SurfaceCard,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onToggleLoop() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Loop,
                            contentDescription = "Loop",
                            tint = if (playbackState.loopEnabled) MaterialTheme.colorScheme.primary else SphereColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SphereColors.SurfaceCard,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onCycleSpeed() }
                ) {
                    Text(
                        text = "${"%.2g".format(playbackState.speed)}x",
                        color = if (playbackState.speed != 1.0f) SphereColors.VioletAccent else SphereColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun WaveformEditorCanvas(
    pyramid: WaveformPyramid?,
    playheadFrame: Long,
    selectionStartFrame: Long,
    selectionEndFrame: Long,
    zoomLevel: Float,
    scrollOffsetRatio: Float,
    markers: List<TimelineMarker> = emptyList(),
    regions: List<TimelineRegion> = emptyList(),
    smartIntervals: List<AudioInterval> = emptyList(),
    beatFrames: List<Long> = emptyList(),
    beatGridEnabled: Boolean = false,
    bpm: Float = 120f,
    onSeekFrame: (Long) -> Unit,
    onSelectionDrag: (Long, Long) -> Unit,
    onScrollDelta: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalFrames = pyramid?.totalFrames ?: 0L
    val visibleSpan = if (totalFrames > 0L) max(64L, (totalFrames / zoomLevel.coerceAtLeast(1f)).toLong()) else 0L
    val maxStart = (totalFrames - visibleSpan).coerceAtLeast(0L)
    val viewStart = (maxStart * scrollOffsetRatio.coerceIn(0f, 1f)).toLong()
    val viewEnd = (viewStart + visibleSpan).coerceAtMost(totalFrames)

    val primary = MaterialTheme.colorScheme.primary
    val accentBlue = MaterialTheme.colorScheme.secondary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF060910))
            .border(1.dp, SphereColors.BorderSubtle, RoundedCornerShape(14.dp))
    ) {
        if (pyramid == null || totalFrames <= 0L) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Import or record audio to visualize waveform",
                    color = SphereColors.TextMuted,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            return@Box
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(totalFrames, viewStart, viewEnd) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val tapped = viewStart + ((viewEnd - viewStart) * ratio).toLong()
                        onSeekFrame(tapped)
                    }
                }
                .pointerInput(totalFrames, viewStart, viewEnd, zoomLevel) {
                    var dragStartFrame = 0L
                    detectDragGestures(
                        onDragStart = { offset ->
                            val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            dragStartFrame = viewStart + ((viewEnd - viewStart) * ratio).toLong()
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (change.position.y < size.height * 0.25f && zoomLevel > 1.05f) {
                                // Dragging in top ruler pans horizontally when zoomed in
                                onScrollDelta(-dragAmount.x / size.width.coerceAtLeast(1))
                            } else {
                                val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val curFrame = viewStart + ((viewEnd - viewStart) * ratio).toLong()
                                val s = min(dragStartFrame, curFrame)
                                val e = max(dragStartFrame, curFrame)
                                onSelectionDrag(s, e)
                            }
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val midY = h * 0.52f
            val ampHeight = h * 0.40f
            val span = (viewEnd - viewStart).coerceAtLeast(1L).toFloat()

            fun frameToX(f: Long): Float = ((f - viewStart).toFloat() / span) * w

            // Background grid lines
            for (g in 1..3) {
                val y = h * (g / 4f)
                drawLine(Color(0xFF131A29), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            drawLine(Color(0xFF1E293B), Offset(0f, midY), Offset(w, midY), strokeWidth = 1.2f)

            // Regions overlay
            for (reg in regions) {
                if (reg.endFrame >= viewStart && reg.startFrame <= viewEnd) {
                    val x0 = frameToX(reg.startFrame).coerceIn(0f, w)
                    val x1 = frameToX(reg.endFrame).coerceIn(0f, w)
                    drawRect(
                        color = SphereColors.BlueAccent.copy(alpha = 0.14f),
                        topLeft = Offset(x0, 0f),
                        size = Size((x1 - x0).coerceAtLeast(2f), h)
                    )
                }
            }

            // Smart silence/pause intervals highlight
            for (iv in smartIntervals) {
                if (iv.endFrame >= viewStart && iv.startFrame <= viewEnd) {
                    val x0 = frameToX(iv.startFrame).coerceIn(0f, w)
                    val x1 = frameToX(iv.endFrame).coerceIn(0f, w)
                    drawRect(
                        color = SphereColors.AmberWarn.copy(alpha = 0.25f),
                        topLeft = Offset(x0, 0f),
                        size = Size((x1 - x0).coerceAtLeast(2f), h)
                    )
                }
            }

            // Beat grid lines
            if (beatGridEnabled && pyramid.sampleRate > 0) {
                val beatStep = ((60.0 / bpm.coerceIn(40f, 240f)) * pyramid.sampleRate).toLong().coerceAtLeast(1L)
                var bFrame = (viewStart / beatStep) * beatStep
                var guard = 0
                while (bFrame <= viewEnd && guard < 128) {
                    val bx = frameToX(bFrame)
                    if (bx in 0f..w) {
                        drawLine(SphereColors.VioletAccent.copy(alpha = 0.28f), Offset(bx, 0f), Offset(bx, h), strokeWidth = 1f)
                    }
                    bFrame += beatStep
                    guard++
                }
            }
            for (bf in beatFrames) {
                if (bf in viewStart..viewEnd) {
                    val bx = frameToX(bf)
                    drawLine(SphereColors.VioletAccent.copy(alpha = 0.55f), Offset(bx, h - 18f), Offset(bx, h), strokeWidth = 2f)
                }
            }

            // Selection region highlight
            if (selectionEndFrame > selectionStartFrame) {
                val sx0 = frameToX(selectionStartFrame).coerceIn(0f, w)
                val sx1 = frameToX(selectionEndFrame).coerceIn(0f, w)
                if (sx1 > sx0) {
                    drawRect(
                        color = primary.copy(alpha = 0.16f),
                        topLeft = Offset(sx0, 0f),
                        size = Size(sx1 - sx0, h)
                    )
                    drawLine(primary, Offset(sx0, 0f), Offset(sx0, h), strokeWidth = 2f)
                    drawLine(primary, Offset(sx1, 0f), Offset(sx1, h), strokeWidth = 2f)
                    drawCircle(primary, radius = 6f, center = Offset(sx0, 10f))
                    drawCircle(primary, radius = 6f, center = Offset(sx1, 10f))
                }
            }

            // Waveform peak bars
            val buckets = (w / 2.5f).toInt().coerceIn(80, 480)
            val (mins, maxs) = pyramid.getWindow(viewStart, viewEnd, buckets)
            val barW = w / max(1, mins.size)
            val waveBrush = Brush.verticalGradient(
                colors = listOf(primary, accentBlue, primary)
            )
            for (i in mins.indices) {
                val x = i * barW + barW * 0.5f
                val topY = midY - (maxs[i].coerceIn(0f, 1f) * ampHeight)
                val botY = midY - (mins[i].coerceIn(-1f, 0f) * ampHeight)
                val barH = (botY - topY).coerceAtLeast(2f)
                drawLine(
                    brush = waveBrush,
                    start = Offset(x, topY),
                    end = Offset(x, topY + barH),
                    strokeWidth = max(1.4f, barW * 0.72f)
                )
            }

            // Markers
            for (m in markers) {
                if (m.frame in viewStart..viewEnd) {
                    val mx = frameToX(m.frame)
                    drawLine(SphereColors.EmeraldMeter, Offset(mx, 0f), Offset(mx, h), strokeWidth = 2f)
                    drawCircle(SphereColors.EmeraldMeter, radius = 5f, center = Offset(mx, h - 8f))
                }
            }

            // Playhead cursor
            if (playheadFrame in viewStart..viewEnd) {
                val px = frameToX(playheadFrame)
                drawLine(Color.White, Offset(px, 0f), Offset(px, h), strokeWidth = 2.4f)
                drawCircle(Color.White, radius = 5f, center = Offset(px, 8f))
            }
        }
    }
}

@Composable
fun SpectrumAnalyzerCanvas(
    snapshot: AudioAnalysisSnapshot,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val violet = SphereColors.VioletAccent
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF060910))
            .border(1.dp, SphereColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val bands = snapshot.spectrumBandsDb
            if (bands.isEmpty()) return@Canvas
            val w = size.width
            val h = size.height
            val stepW = w / bands.size
            val path = Path()

            for (i in bands.indices) {
                val norm = ((bands[i] + 90f) / 90f).coerceIn(0.02f, 1f)
                val barH = norm * h
                val x = i * stepW
                val y = h - barH
                drawRect(
                    brush = Brush.verticalGradient(listOf(violet, primary)),
                    topLeft = Offset(x + 1f, y),
                    size = Size((stepW - 2f).coerceAtLeast(1.5f), barH)
                )
                val cx = x + stepW * 0.5f
                if (i == 0) path.moveTo(cx, y) else path.lineTo(cx, y)
            }
            drawPath(path, color = Color.White.copy(alpha = 0.7f), style = Stroke(width = 1.6f))
        }
        Text(
            text = "SPECTRUM  20Hz – 20kHz  |  Peak ${"%.0f".format(snapshot.dominantFreqHz)} Hz",
            color = SphereColors.TextMuted,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            modifier = Modifier.align(Alignment.TopStart)
        )
    }
}

@Composable
fun MetersSummaryStrip(
    snapshot: AudioAnalysisSnapshot,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = SphereColors.SurfaceElevated,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SphereColors.BorderSubtle, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MeterCell("PEAK", "${"%.1f".format(snapshot.peakDb)} dB", if (snapshot.peakDb > -0.3f) SphereColors.RoseClip else SphereColors.EmeraldMeter)
            MeterCell("RMS", "${"%.1f".format(snapshot.rmsDb)} dB", SphereColors.CyanAccent)
            MeterCell("TRUE PK", "${"%.1f".format(snapshot.truePeakDb)} dBTP", if (snapshot.truePeakDb > -0.5f) SphereColors.AmberWarn else SphereColors.BlueAccent)
            MeterCell("LUFS-I", "${"%.1f".format(snapshot.lufsIntegrated)} LUFS", SphereColors.VioletAccent)
            MeterCell("CLIPS", "${snapshot.clippedSamples}", if (snapshot.clippedSamples > 0) SphereColors.RoseClip else SphereColors.TextSecondary)
        }
    }
}

@Composable
private fun MeterCell(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = SphereColors.TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        Text(value, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun DawSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = SphereColors.TextSecondary)
            Text(valueLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = SphereColors.BorderSubtle
            ),
            modifier = Modifier.height(28.dp)
        )
    }
}
