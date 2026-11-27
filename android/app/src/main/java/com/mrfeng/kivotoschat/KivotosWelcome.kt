package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun KivotosWelcomeMark(modifier: Modifier = Modifier, compact: Boolean = false, shortViewport: Boolean = false) {
    val palette = MaterialTheme.colorScheme
    val crimson = Color(0xFFE11D2E)
    val narrow = LocalDensity.current.fontScale > 1.2f
    val boxSize = if (shortViewport) 72.dp else if (compact) 92.dp else 134.dp
    val logoSize = if (shortViewport) 44.dp else if (compact) 56.dp else 74.dp
    val logoCorner = if (shortViewport) 11.dp else if (compact) 14.dp else 19.dp
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(boxSize), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val d = size.minDimension
                drawCircle(
                    Brush.radialGradient(
                        listOf(crimson.copy(alpha = .14f), palette.onSurface.copy(alpha = .04f), Color.Transparent),
                        center, d * .52f
                    )
                )
                drawCircle(palette.onSurface.copy(alpha = .12f), d * .37f, style = Stroke(1.dp.toPx()))
                val diameter = d * .88f
                val edge = (d - diameter) / 2
                drawArc(
                    crimson.copy(alpha = .52f), -72f, 92f, false, Offset(edge, edge), Size(diameter, diameter),
                    style = Stroke(1.35.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    palette.onSurface.copy(alpha = .24f), 106f, 58f, false, Offset(edge, edge), Size(diameter, diameter),
                    style = Stroke(1.15.dp.toPx(), cap = StrokeCap.Round)
                )
                drawCircle(crimson, 2.8.dp.toPx(), Offset(d * .79f, d * .16f))
                drawCircle(palette.onSurface.copy(alpha = .45f), 1.8.dp.toPx(), Offset(d * .16f, d * .74f))
            }
            Surface(
                shape = RoundedCornerShape(logoCorner),
                color = Color(0xFF09090B),
                shadowElevation = 8.dp
            ) {
                Image(
                    painter = painterResource(R.drawable.brand_r1_mark),
                    contentDescription = "KivotosChat",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(logoSize).clip(RoundedCornerShape(logoCorner))
                )
            }
        }
        Spacer(Modifier.height(if (compact || shortViewport) 4.dp else 10.dp))
        if (!compact) Text("KivotosChat", color = palette.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold, letterSpacing = 2.0.sp, modifier = Modifier.padding(bottom = if (shortViewport) 3.dp else 10.dp))
        val title = if (compact || narrow) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium
        WelcomeHeadline(title, animate = !compact)
    }
}

@Composable
private fun WelcomeHeadline(style: TextStyle, animate: Boolean) {
    var played by rememberSaveable { mutableStateOf(false) }
    val reducedMotion = !android.animation.ValueAnimator.areAnimatorsEnabled()
    val animateNow = remember { animate && !played && !reducedMotion }
    val intro = remember { Animatable(if (animateNow) 0f else 1f) }
    val settle = remember { Animatable(if (animateNow) 0f else 1f) }
    val phrase = remember { Animatable(if (animateNow) 0f else 1f) }
    var showI by remember { mutableStateOf(!animateNow) }
    var showIntro by remember { mutableStateOf(animateNow) }
    var width by remember { mutableIntStateOf(0) }
    var letter by remember { mutableIntStateOf(0) }
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(animateNow) {
        if (!animateNow) return@LaunchedEffect
        intro.animateTo(1f, tween(270))
        delay(520)
        intro.animateTo(0f, tween(210))
        showIntro = false
        showI = true
        delay(335)
        settle.animateTo(1f, tween(680, easing = LinearOutSlowInEasing))
        phrase.animateTo(1f, tween(300))
        played = true
    }
    Box(Modifier.onSizeChanged { width = it.width }, contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("I", Modifier.onSizeChanged { letter = it.width }.graphicsLayer { alpha = 0f }.clearAndSetSemantics {},
                style = style, fontFamily = FontFamily.Serif, maxLines = 1)
            Text("We can fix that", Modifier.graphicsLayer {
                alpha = phrase.value
                translationY = (1f - phrase.value) * 4.dp.toPx()
            }.then(if (phrase.value == 0f) Modifier.clearAndSetSemantics {} else Modifier),
                style = style, fontWeight = FontWeight.SemiBold, color = scheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showIntro) {
            Text("you look lonely", Modifier.graphicsLayer { alpha = intro.value; translationY = (1f - intro.value) * 5.dp.toPx() },
                style = style, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showI) {
            val strike = (settle.value / 0.54f).coerceIn(0f, 1f)
            Text("I", Modifier.align(Alignment.CenterStart)
                .offset { IntOffset(((width - letter) * (1f - settle.value) * 0.5f).roundToInt(), 0) }
                .drawWithContent {
                    drawContent()
                    if (strike > 0f) drawLine(Color(0xFFE11D2E), Offset(0f, size.height * 0.54f),
                        Offset(size.width * strike, size.height * 0.51f), 1.85.dp.toPx(), StrokeCap.Round)
                }, style = style, fontFamily = FontFamily.Serif, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun StrictWorldlineChip(position: WorldlinePosition?, present: Int = 0, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.End) {
        Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
            Text("严格世界线 · " + (position?.position?.location ?: "待确定地点") +
                (if (present > 0) " · 在场 $present 人" else ""),
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
