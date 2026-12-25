package com.kaiec.videoapp.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * For everything that changes: `Modifier.scale(1f)`, `alpha(1f)` and `rotate(0f)` have no layer while other values do.
 * When an animation arrives there, the layer goes, and a button that was just selected can vanish. Here it always stays.
 */
fun Modifier.zoom(factor: Float): Modifier = graphicsLayer { scaleX = factor; scaleY = factor }
fun Modifier.fade(opacity: Float): Modifier = graphicsLayer { alpha = opacity }
fun Modifier.spin(degrees: Float): Modifier = graphicsLayer { rotationZ = degrees }

/** Squishy press feedback – everything tappable bounces a little. */
@Composable
fun Modifier.bouncyClick(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.92f else 1f, spring(dampingRatio = 0.45f, stiffness = 600f), label = "bounce")
    return this
        .zoom(s)
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    brush: Brush = Skin.brand,
    contentColor: Color = Color.White,
    height: Dp = 48.dp,
) {
    Row(
        modifier
            .fade(if (enabled) 1f else 0.45f)
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(brush)
            .bouncyClick(enabled, onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = contentColor, modifier = Modifier.size(20.dp))
            Box(Modifier.size(8.dp))
        }
        Text(text, color = contentColor, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

/** Rounded selectable chip with a gradient border when selected. */
@Composable
fun Pill(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .fade(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(if (selected && filled) Skin.brand else SolidColor(if (selected) Skin.Surface3 else Skin.Surface2))
            .border(BorderStroke(2.dp, if (selected && !filled) Skin.brand else SolidColor(Color.Transparent)), shape)
            .bouncyClick(enabled, onClick)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** Soft colour blobs behind screens. */
fun Modifier.blobBackground() = drawBehind {
    drawRect(Skin.Bg)
    drawCircle(
        Brush.radialGradient(listOf(Skin.Purple.copy(alpha = 0.35f), Color.Transparent), center = Offset(size.width * 0.1f, size.height * 0.05f), radius = size.width * 0.8f),
        radius = size.width * 0.8f, center = Offset(size.width * 0.1f, size.height * 0.05f),
    )
    drawCircle(
        Brush.radialGradient(listOf(Skin.Pink.copy(alpha = 0.22f), Color.Transparent), center = Offset(size.width * 1.0f, size.height * 0.45f), radius = size.width * 0.7f),
        radius = size.width * 0.7f, center = Offset(size.width * 1.0f, size.height * 0.45f),
    )
    drawCircle(
        Brush.radialGradient(listOf(Skin.Cyan.copy(alpha = 0.12f), Color.Transparent), center = Offset(size.width * 0.2f, size.height * 1.0f), radius = size.width * 0.8f),
        radius = size.width * 0.8f, center = Offset(size.width * 0.2f, size.height * 1.0f),
    )
}

