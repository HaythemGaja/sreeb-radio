package com.mizan.sreebradio

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sin

/** Dark slate + gold tokens (Concept 01) with frosted-glass surfaces. */
object G {
    val Canvas = Color(0xFF0A0E14)
    val TextPrimary = Color(0xFFF4F7FB)
    val TextSecondary = Color(0xFFC2D0DE)
    val TextDim = Color(0xFF8494A7)
    val Gold = Color(0xFFD4A64A)
    val GoldLight = Color(0xFFEBCB85)
    val Mint = Color(0xFF71F6C0)
    val Red = Color(0xFFFF5A5A)
    val GlassBorder = Color.White.copy(alpha = 0.16f)
    val GlassBorderSoft = Color.White.copy(alpha = 0.09f)

    fun glassBrush(focused: Boolean = false, selected: Boolean = false): Brush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = when { focused -> 0.20f; selected -> 0.15f; else -> 0.10f }),
            Color.White.copy(alpha = when { focused -> 0.10f; selected -> 0.08f; else -> 0.045f }),
            Color(0xFF8FB4D8).copy(alpha = 0.05f)
        )
    )
}

/**
 * Frosted-glass panel: translucent gradient fill, soft top highlight border,
 * depth shadow. Real backdrop blur is not used for panels (perf on 32-bit Onn);
 * translucency over the ambient glow reads as frosted glass. Focus = gold ring.
 */
fun Modifier.glass(shape: RoundedCornerShape = RoundedCornerShape(16.dp),
                   focused: Boolean = false, selected: Boolean = false): Modifier = this
    .shadow(if (focused) 14.dp else 6.dp, shape, clip = false,
        ambientColor = Color.Black.copy(alpha = 0.55f), spotColor = Color.Black.copy(alpha = 0.55f))
    .clip(shape)
    .background(G.glassBrush(focused, selected))
    .border(if (focused) 2.dp else 1.dp,
        if (focused) G.Gold else if (selected) G.Gold.copy(alpha = 0.55f) else G.GlassBorder, shape)

/** Rich dark-slate ambient background: gradient, soft gold/teal glows, dot field, wave lines. Static = cheap. */
@Composable
fun AmbientBackground() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF101823), Color(0xFF0A0E14), Color(0xFF070A0F))))
        // soft glows
        drawCircle(Brush.radialGradient(
            listOf(G.Gold.copy(alpha = 0.16f), Color.Transparent),
            center = Offset(size.width * 0.82f, size.height * 0.05f), radius = size.width * 0.42f),
            radius = size.width * 0.42f, center = Offset(size.width * 0.82f, size.height * 0.05f))
        drawCircle(Brush.radialGradient(
            listOf(Color(0xFF2E6E8E).copy(alpha = 0.20f), Color.Transparent),
            center = Offset(size.width * 0.08f, size.height * 0.95f), radius = size.width * 0.4f),
            radius = size.width * 0.4f, center = Offset(size.width * 0.08f, size.height * 0.95f))
        drawCircle(Brush.radialGradient(
            listOf(Color(0xFF3E5C8A).copy(alpha = 0.13f), Color.Transparent),
            center = Offset(size.width * 0.45f, size.height * 0.45f), radius = size.width * 0.35f),
            radius = size.width * 0.35f, center = Offset(size.width * 0.45f, size.height * 0.45f))
        // faint dot field (map feel), upper right
        val step = size.width / 46f
        for (row in 0..10) for (col in 26..45) {
            val a = 0.05f + 0.05f * kotlin.math.abs(sin(col * 0.7f + row * 1.3f))
            drawCircle(Color.White.copy(alpha = a), 1.6f,
                Offset(col * step, row * step * 0.8f + 14f))
        }
        // flowing wave lines along the bottom
        for (k in 0..3) {
            val path = androidx.compose.ui.graphics.Path()
            val baseY = size.height * (0.86f + k * 0.035f)
            path.moveTo(0f, baseY)
            var x = 0f
            while (x <= size.width) {
                path.lineTo(x, baseY + sin(x / size.width * 6.28f * 1.6f + k * 1.1f) * size.height * 0.018f)
                x += size.width / 60f
            }
            drawPath(path, G.Gold.copy(alpha = 0.10f - k * 0.02f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f))
        }
    }
}

private val artCache = java.util.Collections.synchronizedMap(mutableMapOf<String, ImageBitmap?>())

@Composable
fun rememberArt(url: String): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(artCache[url], url) {
        if (url.isBlank() || url.endsWith(".svg", true)) { value = null; return@produceState }
        if (artCache.containsKey(url)) { value = artCache[url]; return@produceState }
        value = withContext(Dispatchers.IO) {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000; readTimeout = 5000; setRequestProperty("User-Agent", Net.UA)
                }
                val b = conn.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
                artCache[url] = b; b
            } catch (_: Exception) { artCache[url] = null; null }
        }
    }
    return bmp
}

/** Station thumbnail if available; otherwise a drawn frosted tile (initial + mini wave). */
@Composable
fun StationArt(station: Station, size: Dp, corner: Dp = 14.dp) {
    val bmp = rememberArt(station.favicon)
    val shape = RoundedCornerShape(corner)
    Box(Modifier.size(size).clip(shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.05f))))
        .border(1.dp, G.GlassBorder, shape), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            // drawn fallback tile
            Canvas(Modifier.fillMaxSize()) {
                val seed = station.name.hashCode()
                val hues = listOf(Color(0xFF2E4A6E), Color(0xFF4A3A1E), Color(0xFF274E4A), Color(0xFF3E2E5C))
                drawRect(Brush.verticalGradient(listOf(hues[kotlin.math.abs(seed) % hues.size].copy(alpha = 0.85f),
                    Color(0xFF10161F))))
                val heights = listOf(0.2f, 0.4f, 0.58f, 0.32f, 0.46f)
                heights.forEachIndexed { i, h ->
                    val x = this.size.width * (0.62f + i * 0.07f)
                    drawLine(G.Gold.copy(alpha = 0.75f),
                        Offset(x, this.size.height * (0.78f - h / 2)),
                        Offset(x, this.size.height * (0.78f + h / 2)),
                        strokeWidth = this.size.width * 0.028f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            Text(station.name.trim().firstOrNull()?.uppercase() ?: "S",
                color = G.GoldLight, fontSize = (size.value * 0.44f).sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 2.dp))
        }
    }
}

/**
 * Background artwork layer for the stage: station art blurred + darkened
 * behind name/soundwave/icon; gradient fallback when no art.
 */
@Composable
fun StationBackdrop(station: Station, modifier: Modifier = Modifier) {
    val bmp = rememberArt(station.favicon)
    Box(modifier) {
        if (bmp != null) {
            val m = if (Build.VERSION.SDK_INT >= 31) Modifier.fillMaxSize().blur(22.dp)
                    else Modifier.fillMaxSize()
            Image(bmp, null, m, contentScale = ContentScale.Crop, alpha = 0.75f)
        } else {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF24344C), Color(0xFF3A2E18), Color(0xFF14202E))))
                val heights = listOf(0.3f, 0.55f, 0.8f, 0.45f, 0.65f, 0.38f, 0.6f)
                heights.forEachIndexed { i, h ->
                    val x = size.width * (0.55f + i * 0.06f)
                    drawLine(G.Gold.copy(alpha = 0.28f),
                        Offset(x, size.height * (0.5f - h / 2)),
                        Offset(x, size.height * (0.5f + h / 2)),
                        strokeWidth = size.width * 0.012f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        // frosted scrim so text stays readable over the art
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(
            Color(0xFF0A0E14).copy(alpha = 0.82f),
            Color(0xFF0A0E14).copy(alpha = 0.55f),
            Color(0xFF0A0E14).copy(alpha = 0.35f)))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            Color.White.copy(alpha = 0.14f), Color.Transparent, Color.Black.copy(alpha = 0.18f)))))
    }
}
