package io.github.raghavsatyadev.dashlink.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/** Decodes a JPEG preview frame into a Compose [ImageBitmap], or null when invalid. */
expect fun decodeJpegImageBitmap(bytes: ByteArray): ImageBitmap?

/**
 * 16:9 live preview surface. Renders [frame] when live JPEG frames are arriving, falling back to a
 * dark placeholder in sample mode, previews, or while connecting.
 */
@Composable
fun LivePreviewSurface(
  frame: ImageBitmap?,
  placeholderLabel: String,
  modifier: Modifier = Modifier,
  overlay: @Composable BoxScope.() -> Unit = {},
) {
  Box(
    modifier
      .fillMaxWidth()
      .aspectRatio(16f / 9f)
      .clip(RoundedCornerShape(20.dp))
      .background(Color.Black),
    contentAlignment = Alignment.Center,
  ) {
    if (frame != null) {
      Image(
        bitmap = frame,
        contentDescription = placeholderLabel,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Text(placeholderLabel, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge)
    }
    overlay()
  }
}
