package com.hakai.music.presentation.theme

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.hakai.music.BuildConfig
import kotlinx.coroutines.launch

/** True on a television: driven by a remote, seen from a sofa, always landscape. */
val LocalIsTv = staticCompositionLocalOf { false }

/**
 * Debug builds can be put in TV mode on any device, to work on it without a television:
 * `adb shell settings put global hakai_tv 1`, then restart the app.
 */
fun isTelevision(context: Context): Boolean =
    context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        (BuildConfig.DEBUG && Settings.Global.getInt(context.contentResolver, "hakai_tv", 0) == 1)

/**
 * Makes whatever the remote is on visible. Touch barely needs a focus state, so the app has none;
 * replacing the default indication gives every clickable one without touching the screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvFocusIndication(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalIndication provides FocusRingIndication,
        // Icon buttons bring their own ripple and ignore LocalIndication.
        LocalRippleConfiguration provides RippleConfiguration(
            color = Color.White,
            rippleAlpha = RippleAlpha(
                draggedAlpha = 0.3f,
                focusedAlpha = 0.35f,
                hoveredAlpha = 0.2f,
                pressedAlpha = 0.4f,
            ),
        ),
        content = content,
    )
}

private object FocusRingIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = FocusRingNode(interactionSource)
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)
}

private class FocusRingNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { interaction ->
                val now = when (interaction) {
                    is FocusInteraction.Focus -> true
                    is FocusInteraction.Unfocus -> false
                    else -> return@collect
                }
                if (now != focused) {
                    focused = now
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!focused) return
        // Chips and small buttons are pills in this app; anything taller is a row or a card.
        val pill = size.height <= 44.dp.toPx() && size.width > size.height * 1.5f
        val radius = if (pill) size.height / 2 else 10.dp.toPx()
        val stroke = 2.dp.toPx()
        drawRoundRect(Color.White.copy(alpha = 0.14f), cornerRadius = CornerRadius(radius))
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(radius),
            style = Stroke(stroke),
        )
    }
}

/** A ring outside the element, for controls that are white themselves. Goes before any clip. */
@Composable
fun Modifier.tvFocusRing(shape: Shape): Modifier {
    if (!LocalIsTv.current) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.hasFocus }.drawWithContent {
        drawContent()
        if (focused) {
            val gap = 4.dp.toPx()
            val outline = shape.createOutline(Size(size.width + gap * 2, size.height + gap * 2), layoutDirection, this)
            translate(-gap, -gap) { drawOutline(outline, Color.White, style = Stroke(2.dp.toPx())) }
        }
    }
}

/** A sheet's drag handle takes focus before its first row does, and a remote cannot drag it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun tvSheetHandle(): (@Composable () -> Unit)? =
    if (LocalIsTv.current) null else { { BottomSheetDefaults.DragHandle() } }

/** A single-line text field keeps Up and Down for its cursor, which strands a remote inside it. */
@Composable
fun Modifier.tvLeaveWithArrows(): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionUp -> FocusDirection.Up
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
        true
    }
}
