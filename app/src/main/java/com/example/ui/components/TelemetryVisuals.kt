package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SpeedSample
import com.example.data.TunnelStatus
import com.example.ui.theme.ElectricSky
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalRed
import kotlin.math.min

@Composable
fun PulseConnectOrb(
    status: TunnelStatus,
    elapsedText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent by animateColorAsState(
        targetValue = when (status) {
            TunnelStatus.CONNECTED -> PulseCyan
            TunnelStatus.CONNECTING, TunnelStatus.RECONNECTING, TunnelStatus.STOPPING -> SignalAmber
            TunnelStatus.ERROR -> SignalRed
            TunnelStatus.DISCONNECTED -> ElectricSky
        },
        animationSpec = tween(420),
        label = "orbAccent",
    )

    val infinite = rememberInfiniteTransition(label = "orbPulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.0f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (status == TunnelStatus.CONNECTED) 2400 else 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulsePhase",
    )
    val sweepAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweepAngle",
    )

    val cdText = stringResource(R.string.cd_power_button)
    Box(
        modifier = modifier
            .size(236.dp)
            .semantics { contentDescription = cdText },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = min(size.width, size.height) / 2f

            // Ambient radial halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = if (status == TunnelStatus.CONNECTED) 0.24f else 0.14f),
                        accent.copy(alpha = 0.04f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxR,
                ),
                radius = maxR,
                center = center,
            )

            // Expanding pulse ring when active or connecting
            if (status == TunnelStatus.CONNECTED || status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING) {
                val ringR = maxR * (0.64f + 0.34f * pulse)
                val ringAlpha = (1f - pulse) * 0.45f
                drawCircle(
                    color = accent.copy(alpha = ringAlpha),
                    radius = ringR,
                    center = center,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }

            // Outer calibrated dial ring
            val dialR = maxR * 0.72f
            drawCircle(
                color = accent.copy(alpha = 0.20f),
                radius = dialR,
                center = center,
                style = Stroke(width = 3.dp.toPx()),
            )

            // Sweeping arc when connecting
            if (status == TunnelStatus.CONNECTING || status == TunnelStatus.RECONNECTING || status == TunnelStatus.STOPPING) {
                drawArc(
                    color = accent,
                    startAngle = sweepAngle,
                    sweepAngle = 105f,
                    useCenter = false,
                    topLeft = Offset(center.x - dialR, center.y - dialR),
                    size = Size(dialR * 2f, dialR * 2f),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )
            } else if (status == TunnelStatus.CONNECTED) {
                drawCircle(
                    color = accent.copy(alpha = 0.85f),
                    radius = dialR,
                    center = center,
                    style = Stroke(width = 3.5.dp.toPx()),
                )
            }
        }

        val interaction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .size(146.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    ),
                )
                .border(1.5.dp, accent.copy(alpha = 0.65f), CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = true, color = accent),
                    onClick = onClick,
                )
                .testTag("power_connect_button"),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = if (status == TunnelStatus.CONNECTED) Icons.Rounded.Shield else Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (status) {
                        TunnelStatus.CONNECTED -> "PROTECTED"
                        TunnelStatus.CONNECTING -> "CONNECTING"
                        TunnelStatus.RECONNECTING -> "RETRYING"
                        TunnelStatus.STOPPING -> "STOPPING"
                        TunnelStatus.ERROR -> "TAP TO RETRY"
                        TunnelStatus.DISCONNECTED -> "CONNECT"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
                )
                if (status == TunnelStatus.CONNECTED && elapsedText.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = elapsedText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun LiveThroughputSparkline(
    samples: List<SpeedSample>,
    modifier: Modifier = Modifier,
) {
    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Subtle horizontal baseline grid
        drawLine(gridColor.copy(alpha = 0.45f), Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1.dp.toPx())
        drawLine(gridColor.copy(alpha = 0.7f), Offset(0f, h - 1.dp.toPx()), Offset(w, h - 1.dp.toPx()), 1.dp.toPx())

        if (samples.size < 2) return@Canvas

        val maxVal = samples.maxOf { maxOf(it.downBytesPerSec, it.upBytesPerSec) }.coerceAtLeast(1024L).toFloat()
        val stepX = w / (samples.size - 1).coerceAtLeast(1)

        val downPath = androidx.compose.ui.graphics.Path()
        val downFill = androidx.compose.ui.graphics.Path()
        val upPath = androidx.compose.ui.graphics.Path()

        samples.forEachIndexed { idx, s ->
            val x = idx * stepX
            val dy = h - ((s.downBytesPerSec / maxVal).coerceIn(0f, 1f) * (h * 0.85f)) - 2.dp.toPx()
            val uy = h - ((s.upBytesPerSec / maxVal).coerceIn(0f, 1f) * (h * 0.85f)) - 2.dp.toPx()
            if (idx == 0) {
                downPath.moveTo(x, dy)
                downFill.moveTo(x, h)
                downFill.lineTo(x, dy)
                upPath.moveTo(x, uy)
            } else {
                downPath.lineTo(x, dy)
                downFill.lineTo(x, dy)
                upPath.lineTo(x, uy)
            }
        }
        downFill.lineTo(w, h)
        downFill.close()

        drawPath(
            path = downFill,
            brush = Brush.verticalGradient(
                colors = listOf(downColor.copy(alpha = 0.28f), Color.Transparent),
            ),
        )
        drawPath(downPath, color = downColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        drawPath(upPath, color = upColor.copy(alpha = 0.85f), style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun SpeedGaugeArc(
    mbps: Double,
    maxScaleMbps: Double = 100.0,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val ratio = (mbps / maxScaleMbps).toFloat().coerceIn(0f, 1f)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeW = 14.dp.toPx()
            val inset = strokeW / 2f + 4.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)

            // Track
            drawArc(
                color = trackColor,
                startAngle = 140f,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )

            // Active sweep
            if (ratio > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(ElectricSky, accent, PulseCyan),
                    ),
                    startAngle = 140f,
                    sweepAngle = 260f * ratio,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = Formatters.formatMbps(mbps),
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Mbps",
                style = MaterialTheme.typography.labelLarge,
                color = accent,
            )
        }
    }
}
