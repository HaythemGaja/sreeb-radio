package com.mizan.sreebradio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Every icon in Sreeb Radio is hand-drawn here on Canvas — no emoji, no icon font. */
enum class IconKind {
    HOME, PLACES, FAVORITE, FAVORITE_FILLED, RECENT, SEARCH, SETTINGS,
    PLAY, PAUSE, NEXT, PREV, HIDE, LIVE, MUSIC, GLOBE, CHECK, BACK, CLOSE, RADIO, MIC,
    EXPAND, SHRINK, BLOCK, SKIP
}

@Composable
fun Icon(kind: IconKind, size: Dp = 22.dp, color: Color = G.TextPrimary, accent: Color = G.Gold) {
    Canvas(Modifier.size(size)) { drawIcon(kind, color, accent) }
}

private fun DrawScope.line(a: Offset, b: Offset, c: Color, w: Float) =
    drawLine(c, a, b, strokeWidth = w, cap = StrokeCap.Round)

private fun DrawScope.poly(points: List<Offset>, c: Color, w: Float, close: Boolean = false) {
    val p = Path().apply {
        moveTo(points[0].x, points[0].y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
        if (close) close()
    }
    drawPath(p, c, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

fun DrawScope.drawIcon(kind: IconKind, color: Color, accent: Color) {
    val s = size.minDimension
    val w = s * 0.085f
    fun o(x: Float, y: Float) = Offset(x * s, y * s)
    when (kind) {
        IconKind.HOME -> {
            poly(listOf(o(0.14f, 0.48f), o(0.5f, 0.16f), o(0.86f, 0.48f)), color, w)
            poly(listOf(o(0.24f, 0.42f), o(0.24f, 0.84f), o(0.76f, 0.84f), o(0.76f, 0.42f)), color, w)
            poly(listOf(o(0.43f, 0.84f), o(0.43f, 0.62f), o(0.57f, 0.62f), o(0.57f, 0.84f)), accent, w)
        }
        IconKind.PLACES -> {
            val p = Path().apply {
                moveTo(0.5f * s, 0.92f * s)
                cubicTo(0.5f * s, 0.92f * s, 0.18f * s, 0.62f * s, 0.18f * s, 0.4f * s)
                cubicTo(0.18f * s, 0.22f * s, 0.32f * s, 0.1f * s, 0.5f * s, 0.1f * s)
                cubicTo(0.68f * s, 0.1f * s, 0.82f * s, 0.22f * s, 0.82f * s, 0.4f * s)
                cubicTo(0.82f * s, 0.62f * s, 0.5f * s, 0.92f * s, 0.5f * s, 0.92f * s)
                close()
            }
            drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(accent, s * 0.11f, o(0.5f, 0.4f))
        }
        IconKind.FAVORITE, IconKind.FAVORITE_FILLED -> {
            val p = Path().apply {
                moveTo(0.5f * s, 0.86f * s)
                cubicTo(0.2f * s, 0.64f * s, 0.12f * s, 0.48f * s, 0.12f * s, 0.34f * s)
                cubicTo(0.12f * s, 0.2f * s, 0.22f * s, 0.12f * s, 0.33f * s, 0.12f * s)
                cubicTo(0.42f * s, 0.12f * s, 0.48f * s, 0.18f * s, 0.5f * s, 0.24f * s)
                cubicTo(0.52f * s, 0.18f * s, 0.58f * s, 0.12f * s, 0.67f * s, 0.12f * s)
                cubicTo(0.78f * s, 0.12f * s, 0.88f * s, 0.2f * s, 0.88f * s, 0.34f * s)
                cubicTo(0.88f * s, 0.48f * s, 0.8f * s, 0.64f * s, 0.5f * s, 0.86f * s)
                close()
            }
            if (kind == IconKind.FAVORITE_FILLED) drawPath(p, accent)
            else drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        IconKind.RECENT -> {
            drawArc(color, 40f, 300f, false, topLeft = o(0.14f, 0.14f),
                size = Size(s * 0.72f, s * 0.72f), style = Stroke(w, cap = StrokeCap.Round))
            poly(listOf(o(0.5f, 0.06f), o(0.86f, 0.14f), o(0.74f, 0.44f)), accent, w)
            line(o(0.5f, 0.5f), o(0.5f, 0.3f), color, w)
            line(o(0.5f, 0.5f), o(0.66f, 0.6f), color, w)
        }
        IconKind.SEARCH -> {
            drawCircle(color, s * 0.3f, o(0.44f, 0.44f), style = Stroke(w))
            line(o(0.66f, 0.66f), o(0.88f, 0.88f), accent, w * 1.15f)
        }
        IconKind.SETTINGS -> {
            for (i in 0 until 8) {
                val a = i * PI / 4
                line(Offset((0.5 + 0.3 * cos(a)).toFloat() * s, (0.5 + 0.3 * sin(a)).toFloat() * s),
                     Offset((0.5 + 0.42 * cos(a)).toFloat() * s, (0.5 + 0.42 * sin(a)).toFloat() * s), color, w * 1.25f)
            }
            drawCircle(color, s * 0.27f, o(0.5f, 0.5f), style = Stroke(w))
            drawCircle(accent, s * 0.1f, o(0.5f, 0.5f))
        }
        IconKind.PLAY -> {
            val p = Path().apply { moveTo(0.32f * s, 0.2f * s); lineTo(0.8f * s, 0.5f * s); lineTo(0.32f * s, 0.8f * s); close() }
            drawPath(p, color)
        }
        IconKind.PAUSE -> {
            drawRoundRect(color, topLeft = o(0.28f, 0.2f), size = Size(s * 0.16f, s * 0.6f), cornerRadius = CornerRadius(s * 0.06f))
            drawRoundRect(color, topLeft = o(0.56f, 0.2f), size = Size(s * 0.16f, s * 0.6f), cornerRadius = CornerRadius(s * 0.06f))
        }
        IconKind.NEXT, IconKind.PREV -> {
            val flip = kind == IconKind.PREV
            fun fx(x: Float) = if (flip) 1f - x else x
            val p = Path().apply {
                moveTo(fx(0.22f) * s, 0.22f * s); lineTo(fx(0.62f) * s, 0.5f * s); lineTo(fx(0.22f) * s, 0.78f * s); close()
            }
            drawPath(p, color)
            drawRoundRect(accent, topLeft = Offset(minOf(fx(0.7f), fx(0.82f)) * s, 0.22f * s),
                size = Size(s * 0.12f, s * 0.56f), cornerRadius = CornerRadius(s * 0.05f))
        }
        IconKind.HIDE -> {
            val p = Path().apply {
                moveTo(0.08f * s, 0.5f * s)
                quadraticBezierTo(0.5f * s, 0.08f * s, 0.92f * s, 0.5f * s)
                quadraticBezierTo(0.5f * s, 0.92f * s, 0.08f * s, 0.5f * s)
                close()
            }
            drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(color, s * 0.13f, o(0.5f, 0.5f), style = Stroke(w))
            line(o(0.16f, 0.86f), o(0.84f, 0.14f), accent, w * 1.1f)
        }
        IconKind.LIVE, IconKind.RADIO -> {
            drawCircle(accent, s * 0.09f, o(0.5f, 0.56f))
            for (r in listOf(0.2f, 0.34f)) {
                drawArc(color, -55f, 110f, false, topLeft = Offset((0.5f - r) * s, (0.56f - r) * s),
                    size = Size(2 * r * s, 2 * r * s), style = Stroke(w, cap = StrokeCap.Round))
                drawArc(color, 125f, 110f, false, topLeft = Offset((0.5f - r) * s, (0.56f - r) * s),
                    size = Size(2 * r * s, 2 * r * s), style = Stroke(w, cap = StrokeCap.Round))
            }
            if (kind == IconKind.RADIO) {
                line(o(0.5f, 0.62f), o(0.34f, 0.92f), color, w)
                line(o(0.5f, 0.62f), o(0.66f, 0.92f), color, w)
                line(o(0.4f, 0.8f), o(0.6f, 0.8f), color, w * 0.8f)
            }
        }
        IconKind.MUSIC -> {
            line(o(0.62f, 0.14f), o(0.62f, 0.66f), color, w)
            line(o(0.62f, 0.14f), o(0.86f, 0.22f), accent, w)
            drawCircle(color, s * 0.14f, o(0.48f, 0.7f))
            drawCircle(accent, s * 0.11f, o(0.76f, 0.62f))
            line(o(0.86f, 0.22f), o(0.86f, 0.58f), color, w)
        }
        IconKind.GLOBE -> {
            drawCircle(color, s * 0.38f, o(0.5f, 0.5f), style = Stroke(w))
            drawArc(color, 90f, 180f, false, topLeft = o(0.32f, 0.12f), size = Size(s * 0.36f, s * 0.76f), style = Stroke(w * 0.8f))
            drawArc(color, -90f, 180f, false, topLeft = o(0.32f, 0.12f), size = Size(s * 0.36f, s * 0.76f), style = Stroke(w * 0.8f))
            line(o(0.13f, 0.38f), o(0.87f, 0.38f), accent, w * 0.8f)
            line(o(0.13f, 0.62f), o(0.87f, 0.62f), accent, w * 0.8f)
        }
        IconKind.MIC -> {
            // Fanous-style microphone: capsule, cradle arc, stem and base.
            drawRoundRect(color, topLeft = o(0.38f, 0.08f), size = Size(s * 0.24f, s * 0.44f),
                cornerRadius = CornerRadius(s * 0.12f))
            drawCircle(accent, s * 0.045f, o(0.5f, 0.2f))
            drawArc(color, 0f, 180f, false, topLeft = o(0.22f, 0.3f),
                size = Size(s * 0.56f, s * 0.48f), style = Stroke(w, cap = StrokeCap.Round))
            line(o(0.5f, 0.78f), o(0.5f, 0.9f), color, w)
            line(o(0.34f, 0.92f), o(0.66f, 0.92f), accent, w)
        }
        IconKind.EXPAND -> {
            poly(listOf(o(0.14f, 0.42f), o(0.14f, 0.14f), o(0.42f, 0.14f)), accent, w * 1.15f)
            poly(listOf(o(0.58f, 0.14f), o(0.86f, 0.14f), o(0.86f, 0.42f)), accent, w * 1.15f)
            poly(listOf(o(0.86f, 0.58f), o(0.86f, 0.86f), o(0.58f, 0.86f)), accent, w * 1.15f)
            poly(listOf(o(0.42f, 0.86f), o(0.14f, 0.86f), o(0.14f, 0.58f)), accent, w * 1.15f)
        }
        IconKind.SHRINK -> {
            poly(listOf(o(0.14f, 0.14f), o(0.4f, 0.4f)), accent, w * 1.15f)
            poly(listOf(o(0.86f, 0.14f), o(0.6f, 0.4f)), accent, w * 1.15f)
            poly(listOf(o(0.86f, 0.86f), o(0.6f, 0.6f)), accent, w * 1.15f)
            poly(listOf(o(0.14f, 0.86f), o(0.4f, 0.6f)), accent, w * 1.15f)
            drawCircle(color, s * 0.07f, o(0.5f, 0.5f))
        }
        IconKind.BLOCK -> {
            drawCircle(color, s * 0.38f, o(0.5f, 0.5f), style = Stroke(w * 1.15f))
            line(o(0.23f, 0.77f), o(0.77f, 0.23f), accent, w * 1.2f)
        }
        IconKind.SKIP -> {
            val p1 = Path().apply { moveTo(0.14f*s, 0.24f*s); lineTo(0.44f*s, 0.5f*s); lineTo(0.14f*s, 0.76f*s); close() }
            drawPath(p1, color)
            val p2 = Path().apply { moveTo(0.44f*s, 0.24f*s); lineTo(0.74f*s, 0.5f*s); lineTo(0.44f*s, 0.76f*s); close() }
            drawPath(p2, accent)
            drawRoundRect(color, topLeft = o(0.78f, 0.24f), size = Size(s*0.1f, s*0.52f), cornerRadius = CornerRadius(s*0.04f))
        }
        IconKind.CHECK -> poly(listOf(o(0.18f, 0.54f), o(0.42f, 0.78f), o(0.84f, 0.24f)), accent, w * 1.2f)
        IconKind.BACK -> poly(listOf(o(0.66f, 0.16f), o(0.34f, 0.5f), o(0.66f, 0.84f)), color, w * 1.2f)
        IconKind.CLOSE -> {
            line(o(0.24f, 0.24f), o(0.76f, 0.76f), color, w * 1.1f)
            line(o(0.76f, 0.24f), o(0.24f, 0.76f), color, w * 1.1f)
        }
    }
}

/** Sreeb Radio mark: gold ring, soundwave bars, broadcast arc. Drawn, used in rail/bootup. */
@Composable
fun LogoMark(size: Dp = 44.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        drawCircle(G.Gold, s * 0.46f, center, style = Stroke(s * 0.045f))
        drawArc(G.GoldLight, -70f, 90f, false, topLeft = Offset(s * 0.08f, s * 0.08f),
            size = Size(s * 0.84f, s * 0.84f), style = Stroke(s * 0.03f, cap = StrokeCap.Round))
        val heights = listOf(0.22f, 0.42f, 0.62f, 0.34f, 0.5f)
        heights.forEachIndexed { i, h ->
            val x = s * (0.3f + i * 0.1f)
            drawLine(if (i == 2) G.GoldLight else G.Gold,
                Offset(x, s * (0.5f - h / 2)), Offset(x, s * (0.5f + h / 2)),
                strokeWidth = s * 0.055f, cap = StrokeCap.Round)
        }
        drawCircle(G.Red, s * 0.045f, Offset(s * 0.78f, s * 0.24f))
    }
}

/** Animated soundwave bars. phase 0..2π from caller; paused = flat low bars. */
@Composable
fun SoundWave(modifier: Modifier = Modifier, playing: Boolean, phase: Float,
              color: Color = G.Gold, bars: Int = 18) {
    Canvas(modifier) {
        val bw = size.width / bars
        for (i in 0 until bars) {
            val t = if (playing) {
                0.35f + 0.65f * kotlin.math.abs(sin(phase + i * 0.85f)) *
                    (0.6f + 0.4f * sin(phase * 0.7f + i * 0.3f))
            } else 0.14f
            val h = (size.height * t).coerceAtLeast(3f)
            drawLine(color.copy(alpha = 0.45f + 0.55f * t),
                Offset(bw * i + bw / 2, (size.height - h) / 2),
                Offset(bw * i + bw / 2, (size.height + h) / 2),
                strokeWidth = bw * 0.58f, cap = StrokeCap.Round)
        }
    }
}

/**
 * Real soundwave: bar heights from recent loudness history (scrolling),
 * colour/alpha from bass/mid/treble. Flat when [active] is false
 * (paused / buffering / ad-muted).
 */
@Composable
fun SoundWaveLevels(modifier: Modifier = Modifier, history: FloatArray,
                    levels: AudioLevels, active: Boolean, bars: Int = 40) {
    Canvas(modifier) {
        val bw = size.width / bars
        for (i in 0 until bars) {
            val idx = (history.size - bars + i).coerceIn(0, history.size - 1)
            val band = when {
                i < bars / 3 -> levels.bass
                i < 2 * bars / 3 -> levels.mid
                else -> levels.treble
            }
            val t = if (active) (0.08f + 0.92f * maxOf(history[idx], band * 0.55f)).coerceIn(0.05f, 1f)
                    else 0.07f
            val h = (size.height * t).coerceAtLeast(3f)
            val col = if (i < bars / 3) G.Gold else if (i < 2 * bars / 3) G.GoldLight else G.Mint
            drawLine(col.copy(alpha = 0.4f + 0.6f * t),
                Offset(bw * i + bw / 2, (size.height - h) / 2),
                Offset(bw * i + bw / 2, (size.height + h) / 2),
                strokeWidth = bw * 0.58f, cap = StrokeCap.Round)
        }
    }
}
