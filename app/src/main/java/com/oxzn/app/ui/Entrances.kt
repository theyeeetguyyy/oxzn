package com.oxzn.app.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Every panel arrives its own way, like a physical thing with its own mechanism:
 * the tuner powers on like an old CRT, the crate is dropped onto the floor, the desk swings
 * open on a hinge, stats flip over like a card, the queue unrolls, the visuals page
 * is a zoom through the lens, settings come down like a roller shutter.
 */
enum class Way { CRT, DROP, HINGE, FLIP, UNROLL, LENS, SHUTTER }

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun AnimatedVisibilityScope.Entrance(way: Way, content: @Composable () -> Unit) {
    val k by transition.animateFloat(
        transitionSpec = {
            if (targetState == EnterExitState.Visible) when (way) {
                Way.CRT -> tween(620, easing = FastOutSlowInEasing)
                Way.DROP, Way.HINGE, Way.FLIP -> spring(dampingRatio = 0.55f, stiffness = 260f)
                Way.UNROLL, Way.SHUTTER -> spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)
                Way.LENS -> tween(420, easing = FastOutSlowInEasing)
            } else tween(if (way == Way.CRT) 380 else 240)
        },
        label = "entrance",
    ) { if (it == EnterExitState.Visible) 1f else 0f }

    when (way) {
        Way.CRT -> {
            // a line of light first, then the picture opens up from it, with a white flash
            val sx = (k / 0.35f).coerceIn(0.002f, 1f)
            val sy = ((k - 0.35f) / 0.65f).coerceIn(0.004f, 1f)
            Box(Modifier.fillMaxSize().graphicsLayer { scaleX = sx; scaleY = sy; alpha = (k * 4f).coerceAtMost(1f) }) {
                content()
                val flash = if (k < 0.35f) 1f else (1f - (k - 0.35f) / 0.4f).coerceIn(0f, 1f)
                if (flash > 0.01f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash * 0.9f)))
            }
        }
        Way.DROP -> Box(Modifier.fillMaxSize().graphicsLayer {
            // falls in from above, lands a little crooked, rocks straight
            translationY = (1f - k) * -size.height * 1.1f
            rotationZ = (1f - k) * -9f
            transformOrigin = TransformOrigin(0.5f, 1f)
        }) { content() }
        Way.HINGE -> Box(Modifier.fillMaxSize().graphicsLayer {
            rotationY = (1f - k) * -82f
            transformOrigin = TransformOrigin(1f, 0.5f)
            cameraDistance = 14f * density
            alpha = (k * 3f).coerceAtMost(1f)
        }) { content() }
        Way.FLIP -> Box(Modifier.fillMaxSize().graphicsLayer {
            rotationX = (1f - k) * 95f
            cameraDistance = 12f * density
            alpha = if (k < 0.08f) 0f else 1f
        }) { content() }
        Way.UNROLL -> Box(Modifier.fillMaxSize().graphicsLayer {
            scaleY = k.coerceAtLeast(0.001f)
            transformOrigin = TransformOrigin(0.5f, 0f)
            rotationZ = (1f - k) * 3f
        }) { content() }
        Way.LENS -> Box(Modifier.fillMaxSize().graphicsLayer {
            // you fall through the lens into the page
            val s = 1f + (1f - k) * 2.2f
            scaleX = s; scaleY = s
            alpha = k
            rotationZ = (1f - k) * 12f
        }) { content() }
        Way.SHUTTER -> Box(Modifier.fillMaxSize().drawWithContent {
            // comes down slat by slat
            val slats = 9
            val h = size.height / slats
            for (i in 0 until slats) {
                val local = (k * (slats + 3) - i).coerceIn(0f, 1f)
                if (local <= 0f) continue
                clipRect(0f, i * h, size.width, i * h + h * local) { this@drawWithContent.drawContent() }
            }
        }) { content() }
    }
}
