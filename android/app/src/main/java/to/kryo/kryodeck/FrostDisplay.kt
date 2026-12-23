package to.kryo.kryodeck

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.delay

/**
 * Shows the picture of Frost's small X11 server ([X11Server]) in an app view.
 * The server's screen is drawn by Wine's windows (winex11.drv); this view
 * shows it scaled to fit. No touch or key input yet.
 */
@Composable
fun FrostDisplay(modifier: Modifier = Modifier) {
    var version by remember { mutableStateOf(-1L) }
    LaunchedEffect(Unit) {
        while (true) {
            version = X11Server.frameVersion
            delay(50)
        }
    }
    val bmp = X11Server.bitmap
    val image = remember(version) { bmp?.asImageBitmap() }
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = "Frost display",
            contentScale = ContentScale.Fit,
            modifier = modifier.background(Color.Black).aspectRatio(16f / 9f),
        )
    } else {
        Box(
            modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (X11Server.running) "The display is running, but no window has drawn yet."
                else "The Frost display is not running. Tap Play first.",
                color = Color(0xFF8C8C8C),
            )
        }
    }
}
