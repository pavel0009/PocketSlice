package com.pavel.pocketslice.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pavel.pocketslice.ui.theme.BambuColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val coverCache = android.util.LruCache<String, Bitmap>(64)

/** Printer picture from assets (profiles/covers/...), with a printer icon as fallback. */
@Composable
fun PrinterImage(asset: String?, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState(asset?.let { coverCache.get(it) }, asset) {
        if (asset.isNullOrEmpty() || value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open(asset).use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }?.also { coverCache.put(asset, it) }
    }
    Box(
        modifier.size(size).clip(RoundedCornerShape(8.dp)).background(BambuColors.PanelRaised),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size).padding(3.dp), contentScale = ContentScale.Fit)
        else Icon(Icons.Default.Print, null, tint = BambuColors.TextDim, modifier = Modifier.size(size * 0.5f))
    }
}
