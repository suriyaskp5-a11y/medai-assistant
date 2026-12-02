package com.medai.assistant.ui.theme

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Soft diagonal gradient with two blurred-looking glow circles. Sits behind auth screens. */
@Composable
fun AuroraBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminanceIsLow()
    val transition = rememberInfiniteTransition(label = "aurora")
    val drift by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift"
    )
    val base = MaterialTheme.colorScheme.background
    Box(modifier = modifier.fillMaxSize().background(base)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Lagoon.copy(alpha = if (dark) 0.45f else 0.30f), Color.Transparent),
                    center = Offset(w * (0.15f + 0.25f * drift), h * 0.10f),
                    radius = w * 0.85f
                ),
                radius = w * 0.85f,
                center = Offset(w * (0.15f + 0.25f * drift), h * 0.10f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Marigold.copy(alpha = if (dark) 0.22f else 0.28f), Color.Transparent),
                    center = Offset(w * (0.95f - 0.25f * drift), h * 0.95f),
                    radius = w * 0.75f
                ),
                radius = w * 0.75f,
                center = Offset(w * (0.95f - 0.25f * drift), h * 0.95f)
            )
        }
        content()
    }
}

private fun Color.luminanceIsLow(): Boolean = (red * 0.299f + green * 0.587f + blue * 0.114f) < 0.35f

/** Springy press feedback shared by every custom button. */
@Composable
private fun rememberPressScale(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press"
    )
    return scale
}

/** Fully rounded gradient call-to-action button with press bounce and a loading state. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val source = remember { MutableInteractionSource() }
    val scale = rememberPressScale(source)
    val alpha by animateFloatAsState(if (enabled || loading) 1f else 0.45f, label = "btnAlpha")
    val brush = Brush.horizontalGradient(listOf(DeepTeal, Lagoon, LagoonBright))
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
            .shadow(if (enabled) 8.dp else 0.dp, CircleShape, ambientColor = Lagoon, spotColor = Lagoon)
            .clip(CircleShape)
            .background(brush)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled && !loading,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(targetState = loading, label = "btnContent") { isLoading ->
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = Color.White,
                    strokeWidth = 2.5.dp
                )
            } else {
                Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, fontSize = 16.sp)
            }
        }
    }
}

/** Compact rounded action chip used for Play EN / Play TA style actions. */
@Composable
fun ActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (() -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    val source = remember { MutableInteractionSource() }
    val scale = rememberPressScale(source)
    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(50))
            .background(container)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            icon()
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = content, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Round icon-only button with a bounce. Filled variant is used for Send. */
@Composable
fun RoundIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    enabled: Boolean = true,
    filled: Boolean = false,
    container: Color = MaterialTheme.colorScheme.surfaceVariant,
    icon: @Composable () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val scale = rememberPressScale(source)
    val bg = if (filled) Brush.linearGradient(listOf(Lagoon, LagoonBright)) else Brush.linearGradient(listOf(container, container))
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { icon() }
}

/** Three bouncing dots shown while the assistant is thinking. */
@Composable
fun TypingDots(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { index ->
            val lift by transition.animateFloat(
                initialValue = 0f, targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1200
                        0f at 0 with LinearOutSlowInEasing
                        1f at 300 with FastOutLinearInEasing
                        0f at 600
                        0f at 1200
                    },
                    repeatMode = RepeatMode.Restart,
                    initialStartOffset = StartOffset(index * 150)
                ),
                label = "dot$index"
            )
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .graphicsLayer { translationY = -10f * lift; alpha = 0.45f + 0.55f * lift }
                    .background(color, CircleShape)
            )
        }
    }
}

/** Entrance helper: fade and rise once when first composed. Use sparingly. */
@Composable
fun Reveal(modifier: Modifier = Modifier, delayMillis: Int = 0, content: @Composable () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(450, delayMillis)) + slideInVertically(tween(450, delayMillis, FastOutSlowInEasing)) { it / 6 }
    ) { content() }
}

/** Small tinted label used for section headers inside answers. */
@Composable
fun SectionTag(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

fun cardBorder(color: Color): BorderStroke = BorderStroke(1.dp, color)
