package com.example.netspeed.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.netspeed.R
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private class Confetti(
    val x: Float, val delay: Float, val speed: Float, val sway: Float, val phase: Float,
    val w: Float, val h: Float, val spin: Float, val color: Color
)

/**
 * Full-screen "thank you" shown once when Pro is bought (or found again on a fresh install):
 * confetti falls, a badge pops in with a soft pulse, then the message fades up.
 */
@Composable
fun ProWelcome(onDone: () -> Unit) {
    val palette = listOf(Color(0xFF3B6DFF), Color(0xFF7C4DFF), Color(0xFF22D3EE), Color(0xFFFFC94D), Color(0xFFFF8A3D), Color(0xFF22B573), Color(0xFFFF5C93))
    val pieces = remember {
        val r = Random(11)
        List(90) {
            Confetti(
                x = r.nextFloat(), delay = r.nextFloat() * 1.6f, speed = .22f + r.nextFloat() * .3f,
                sway = .015f + r.nextFloat() * .03f, phase = r.nextFloat() * 6.28f,
                w = 6f + r.nextFloat() * 8f, h = 10f + r.nextFloat() * 10f, spin = 90f + r.nextFloat() * 360f,
                color = palette[r.nextInt(palette.size)]
            )
        }
    }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = androidx.compose.runtime.withFrameNanos { it }
        while (true) androidx.compose.runtime.withFrameNanos { t = (it - start) / 1_000_000_000f }
    }
    val pop = remember { Animatable(0f) }
    val text = remember { Animatable(0f) }
    val shade = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        shade.animateTo(1f, tween(300))
        pop.animateTo(1f, spring(dampingRatio = .5f, stiffness = Spring.StiffnessLow))
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(550)
        text.animateTo(1f, tween(600, easing = FastOutSlowInEasing))
    }
    val pulse = rememberInfiniteTransition(label = "welcome").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "ring"
    )

    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f * shade.value)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                pieces.forEach { p ->
                    val local = t - p.delay
                    if (local < 0f) return@forEach
                    val span = size.height * 1.15f
                    val y = (local * p.speed * size.height) % span - 30f
                    val x = size.width * (p.x + p.sway * sin(local * 2.2f + p.phase))
                    rotate(degrees = (local * p.spin) % 360f, pivot = Offset(x, y)) {
                        drawRect(p.color, Offset(x - p.w / 2, y - p.h / 2), Size(p.w, p.h))
                    }
                }
            }
            Surface(
                Modifier.padding(horizontal = 28.dp).fillMaxWidth().graphicsLayer {
                    alpha = shade.value; scaleX = .9f + .1f * shade.value; scaleY = .9f + .1f * shade.value
                },
                shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface, tonalElevation = 8.dp
            ) {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                        // two soft rings that keep expanding behind the badge
                        Canvas(Modifier.fillMaxSize()) {
                            listOf(0f, .5f).forEach { off ->
                                val f = (pulse.value + off) % 1f
                                drawCircle(Color(0xFF7C4DFF).copy(alpha = (1f - f) * .35f), radius = size.minDimension * (.34f + .16f * f * 1.5f))
                            }
                        }
                        Box(
                            Modifier.size(96.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                                .clip(CircleShape).background(Brand.gradient),
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.material3.Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(54.dp * pop.value.coerceAtLeast(.01f)))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(
                        Modifier.graphicsLayer { alpha = text.value; translationY = (1f - text.value) * 24f },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(stringResource(R.string.pro_thanks_title), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, lineHeight = 32.sp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.pro_thanks_body), fontSize = 14.sp, lineHeight = 24.sp, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(22.dp))
                        Button(onDone, Modifier.fillMaxWidth().height(52.dp)) {
                            Text(stringResource(R.string.pro_thanks_btn), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
}
