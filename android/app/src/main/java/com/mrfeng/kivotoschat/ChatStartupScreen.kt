package com.mrfeng.kivotoschat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun ChatStartupScreen(failure: String?, retry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.surface).safeDrawingPadding()) {
        val illustrationSize = minOf(196.dp, maxHeight * .42f, maxWidth * .65f)
        Canvas(Modifier.matchParentSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    listOf(colors.primary.copy(alpha = .13f), colors.surface.copy(alpha = 0f)),
                    center = Offset(size.width * .5f, size.height * .44f),
                    radius = size.minDimension * .68f
                )
            )
        }
        Column(Modifier.align(Alignment.Center).widthIn(max = 380.dp)
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            StartupChatIllustration(Modifier.size(illustrationSize), animate = failure == null)
            Spacer(Modifier.height(13.dp))
            Text("KivotosChat", style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold, letterSpacing = .45.sp, color = colors.onSurface)
            Spacer(Modifier.height(7.dp))
            Text(failure ?: "正在载入聊天", style = MaterialTheme.typography.bodyMedium,
                color = if (failure == null) colors.onSurfaceVariant else colors.error, textAlign = TextAlign.Center)
            if (failure != null) {
                Spacer(Modifier.height(14.dp))
                Button(onClick = retry) { Text("重新读取") }
            }
        }
    }
}

@Composable
private fun StartupChatIllustration(modifier: Modifier, animate: Boolean) {
    val context = LocalContext.current
    val allowsMotion = remember(context) {
        android.provider.Settings.Global.getFloat(
            context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) > 0f
    }
    val animation = if (animate && allowsMotion) {
        rememberInfiniteTransition(label = "startup chat").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing)),
            label = "orbit"
        )
    } else null
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val accent = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surface
    val container = MaterialTheme.colorScheme.primaryContainer
    val onContainer = MaterialTheme.colorScheme.onPrimaryContainer
    Canvas(modifier.then(if (animate) Modifier.semantics {
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    } else Modifier)) {
        val phase = animation?.value ?: .18f
        val radians = phase * 2f * PI.toFloat()
        val dy = if (animation == null) 0f else sin(radians) * 5f
        val unit = size.minDimension / 200f
        withTransform({ scale(unit, unit, pivot = Offset.Zero) }) {
            val center = Offset(100f, 100f)
            drawCircle(container.copy(alpha = .4f), 65f, center)
            drawCircle(primary.copy(alpha = .12f), 80f, center, style = Stroke(1.2f))
            drawArc(primary.copy(alpha = .4f), phase * 360f - 94f, 68f, false,
                topLeft = Offset(20f, 20f), size = Size(160f, 160f), style = Stroke(1.8f))
            val satellite = center + Offset(cos(radians - 1.64f) * 80f, sin(radians - 1.64f) * 80f)
            drawCircle(surface, 4.8f, satellite)
            drawCircle(primary, 3f, satellite)
            drawCircle(accent.copy(alpha = .8f), 3.4f, Offset(157f, 49f))
            drawCircle(primary.copy(alpha = .42f), 2.3f, Offset(43f, 146f))
            drawPath(sparkle(152f, 143f, 7f), accent.copy(alpha = .84f))

            val rearY = 61f - dy * .4f
            drawPath(bubbleTail(129f, rearY + 41f, true), container)
            drawRoundRect(container, topLeft = Offset(85f, rearY), size = Size(62f, 45f), cornerRadius = CornerRadius(15f))
            drawRoundRect(onContainer.copy(alpha = .33f), topLeft = Offset(114f, rearY + 14f),
                size = Size(21f, 3f), cornerRadius = CornerRadius(1.5f))
            drawRoundRect(onContainer.copy(alpha = .24f), topLeft = Offset(117f, rearY + 22f),
                size = Size(14f, 3f), cornerRadius = CornerRadius(1.5f))

            val frontY = 86f + dy
            drawRoundRect(primary.copy(alpha = .17f), topLeft = Offset(54f, frontY + 7f),
                size = Size(85f, 53f), cornerRadius = CornerRadius(18f))
            drawPath(bubbleTail(67f, frontY + 48f, false), primary)
            drawRoundRect(primary, topLeft = Offset(49f, frontY),
                size = Size(86f, 53f), cornerRadius = CornerRadius(17f))
            for (dot in 0..2) {
                val beat = if (animation == null) .55f else
                    ((sin(radians * 2f - dot * .88f) + 1f) / 2f)
                drawCircle(onPrimary.copy(alpha = lerp(.56f, 1f, beat)), lerp(3.2f, 4.7f, beat),
                    Offset(75f + dot * 17f, frontY + 27f - beat * 4f))
            }
        }
    }
}

private fun bubbleTail(x: Float, y: Float, right: Boolean) = Path().apply {
    val sign = if (right) 1f else -1f
    moveTo(x - 9f, y - 1f)
    lineTo(x + 9f, y - 1f)
    quadraticTo(x + sign * 6f, y + 11f, x + sign * 10f, y + 11f)
    quadraticTo(x, y + 10f, x - sign * 9f, y + 2f)
    close()
}

private fun sparkle(x: Float, y: Float, r: Float) = Path().apply {
    moveTo(x, y - r)
    quadraticTo(x + 1f, y - 1f, x + r, y)
    quadraticTo(x + 1f, y + 1f, x, y + r)
    quadraticTo(x - 1f, y + 1f, x - r, y)
    quadraticTo(x - 1f, y - 1f, x, y - r)
    close()
}
