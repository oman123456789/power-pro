package om.salah.scanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

/** أيقونات خطية بسيطة (مسارات بمقياس ٢٤×٢٤)، كما في التصميم. */
object Icons {
    const val camera = "M3 8a2 2 0 0 1 2-2h2l1.5-2h7L17 6h2a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M8 13a4 4 0 1 0 8 0a4 4 0 1 0-8 0"
    const val images = "M3 5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M7 21h12a2 2 0 0 0 2-2V7 M17 13l-4-4-8 8"
    const val pdf = "M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z M14 3v6h6 M8 14h8 M8 17h5"
    const val back = "M9 6l6 6-6 6"
    const val next = "M15 6l-6 6 6 6"
    const val close = "M6 6l12 12M18 6L6 18"
    const val check = "M5 12l5 5L20 7"
    const val flash = "M13 2L4 14h7l-1 8 9-12h-7z"
    const val gallery = "M3 6a3 3 0 0 1 3-3h12a3 3 0 0 1 3 3v12a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3z M21 15l-5-5L5 21"
    const val plus = "M12 5v14M5 12h14"
    const val trash = "M4 7h16 M10 11v6 M14 11v6 M6 7l1 13h10l1-13 M9 7V4h6v3"
}

@Composable
fun Icon(d: String, tint: Color, size: Dp, stroke: Float = 2f) {
    val path = remember(d) { PathParser().parsePathString(d).toPath() }
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension / 24f
        scale(s, s, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

fun ar(n: Int): String = n.toString().map { if (it in '0'..'9') '٠' + (it - '0') else it }.joinToString("")
