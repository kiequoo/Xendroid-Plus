package xendroid.compose.ui.design

import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import xendroid.compose.ui.x360.X360Colors
import xendroid.compose.ui.x360.X360Custom

/** The faint light from the upper left that the Xbox 360 Experience's floor carries. */
fun DrawScope.drawMetroWash() {
    drawRect(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0f)),
            center = Offset(size.width * 0.16f, size.height * 0.02f),
            radius = size.maxDimension * 0.7f,
        ),
    )
}

/**
 * The background the dashboard has, for any page of the Xbox 360 Experience: the floor with its
 * light, or the picture the player chose in Settings, darkened as they set it. Home draws the same
 * thing itself ([xendroid.compose.ui.x360.X360Background]); this is for the pages around it.
 */
fun Modifier.metroBackdrop(): Modifier = composed {
    val context = LocalContext.current
    val revision = X360Custom.revision
    val picture = remember(revision) { X360Custom.background(context) }
    if (picture == null) {
        Modifier.background(MetroBackdrop).drawBehind { drawMetroWash() }
    } else {
        val dim = remember(revision) { X360Custom.backgroundDim(context) } / 100f
        val painter = rememberAsyncImagePainter(ImageRequest.Builder(context).data(picture).size(1600, 900).build())
        Modifier.background(X360Colors.bgBottom).drawBehind {
            // Cropped to fill, like the dashboard's own.
            val s = painter.intrinsicSize
            if (s.isSpecified && s.width > 0f && s.height > 0f) {
                val k = maxOf(size.width / s.width, size.height / s.height)
                val w = s.width * k
                val h = s.height * k
                clipRect {
                    translate((size.width - w) / 2f, (size.height - h) / 2f) {
                        with(painter) { draw(Size(w, h)) }
                    }
                }
            }
            drawRect(Color.Black.copy(alpha = dim))
        }
    }
}
