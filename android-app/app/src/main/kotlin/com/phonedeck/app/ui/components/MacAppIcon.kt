package com.phonedeck.app.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts

object MacAppIconCache {
    private val cache = LruCache<String, ImageBitmap>(120)

    fun decode(bundleId: String, iconBase64: String?): ImageBitmap? {
        if (iconBase64.isNullOrBlank()) return null
        val key = "$bundleId:${iconBase64.length}"
        cache.get(key)?.let { return it }
        val decoded = runCatching {
            val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull() ?: return null
        cache.put(key, decoded)
        return decoded
    }
}

/**
 * Renders a real cached macOS app icon streamed from the Mac daemon, falling back to a crisp
 * monochrome hardware monogram badge if the icon has not arrived yet.
 */
@Composable
fun MacAppIcon(
    bundleId: String,
    appName: String,
    iconBase64: String?,
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    val bitmap = remember(bundleId, iconBase64) {
        MacAppIconCache.decode(bundleId, iconBase64)
    }
    val shape = RoundedCornerShape(size * 0.24f)

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = appName,
            contentScale = ContentScale.Fit,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        val initial = appName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "M"
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(DeckColors.SurfaceRaised)
                .border(1.dp, DeckColors.Hairline, shape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                color = DeckColors.InkSecondary,
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = (size.value * 0.42f).sp
            )
        }
    }
}
