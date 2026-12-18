package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object StudioIcons {
    val Play: ImageVector by lazy {
        studioIcon(tr("Play")) {
            moveTo(6f, 4f)
            lineTo(19f, 12f)
            lineTo(6f, 20f)
            close()
        }
    }

    val Pause: ImageVector by lazy {
        studioIcon("Pause") {
            roundedRect(6f, 4f, 4f, 16f, 1f)
            roundedRect(14f, 4f, 4f, 16f, 1f)
        }
    }

    val Stop: ImageVector by lazy {
        studioIcon("Stop") {
            roundedRect(5f, 5f, 14f, 14f, 2f)
        }
    }

    val Repeat: ImageVector by lazy {
        studioIcon("Repeat") {
            moveTo(17f, 2f)
            lineTo(21f, 6f)
            lineTo(17f, 10f)
            moveTo(3f, 11f)
            lineTo(3f, 9f)
            quadTo(3f, 6f, 6f, 6f)
            lineTo(21f, 6f)

            moveTo(7f, 22f)
            lineTo(3f, 18f)
            lineTo(7f, 14f)
            moveTo(21f, 13f)
            lineTo(21f, 15f)
            quadTo(21f, 18f, 18f, 18f)
            lineTo(3f, 18f)
        }
    }

    val Metronome: ImageVector by lazy {
        studioIcon("Metronome") {
            moveTo(9f, 4f)
            lineTo(15f, 4f)
            lineTo(19f, 20f)
            lineTo(5f, 20f)
            close()
            moveTo(7f, 16f)
            lineTo(17f, 16f)
            moveTo(12f, 16f)
            lineTo(18f, 5f)
            circle(15.5f, 9.5f, 1.3f)
        }
    }

    val Gauge: ImageVector by lazy {
        studioIcon("Gauge") {
            moveTo(4.64f, 17.25f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 19.36f, 17.25f)
            moveTo(12f, 4.5f)
            lineTo(12f, 6.5f)
            circle(12f, 14f, 1.5f)
            moveTo(13f, 13f)
            lineTo(16.5f, 8.5f)
        }
    }

    val Timer: ImageVector by lazy {
        studioIcon("Timer") {
            moveTo(10f, 2f)
            lineTo(14f, 2f)
            moveTo(12f, 2f)
            lineTo(12f, 5f)
            moveTo(18.5f, 6.5f)
            lineTo(20f, 5f)
            circle(12f, 13f, 8f)
            moveTo(12f, 13f)
            lineTo(15.5f, 9.5f)
        }
    }

    val Undo: ImageVector by lazy {
        studioIcon("Undo") {
            moveTo(8f, 5f)
            lineTo(4f, 9f)
            lineTo(8f, 13f)
            moveTo(4f, 9f)
            lineTo(15f, 9f)
            arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15f, 19f)
            lineTo(11f, 19f)
        }
    }

    val Redo: ImageVector by lazy {
        studioIcon("Redo") {
            moveTo(16f, 5f)
            lineTo(20f, 9f)
            lineTo(16f, 13f)
            moveTo(20f, 9f)
            lineTo(9f, 9f)
            arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = false, 9f, 19f)
            lineTo(13f, 19f)
        }
    }

    val Copy: ImageVector by lazy {
        studioIcon("Copy") {
            roundedRect(9f, 9f, 11f, 11f, 2f)
            moveTo(5f, 15f)
            lineTo(4.5f, 15f)
            quadTo(3.5f, 15f, 3.5f, 14f)
            lineTo(3.5f, 5f)
            quadTo(3.5f, 4f, 4.5f, 4f)
            lineTo(14f, 4f)
            quadTo(15f, 4f, 15f, 5f)
            lineTo(15f, 5.5f)
        }
    }

    val Paste: ImageVector by lazy {
        studioIcon("Paste") {
            moveTo(16f, 4f)
            lineTo(18f, 4f)
            quadTo(19f, 4f, 19f, 5f)
            lineTo(19f, 19f)
            quadTo(19f, 20f, 18f, 20f)
            lineTo(6f, 20f)
            quadTo(5f, 20f, 5f, 19f)
            lineTo(5f, 5f)
            quadTo(5f, 4f, 6f, 4f)
            lineTo(8f, 4f)
            roundedRect(8f, 2.5f, 8f, 3.5f, 1f)
            moveTo(9f, 11f)
            lineTo(15f, 11f)
            moveTo(9f, 15f)
            lineTo(13f, 15f)
        }
    }

    val FolderOpen: ImageVector by lazy {
        studioIcon("FolderOpen") {
            moveTo(3f, 18f)
            lineTo(3f, 6f)
            quadTo(3f, 5f, 4f, 5f)
            lineTo(9f, 5f)
            lineTo(11f, 8f)
            lineTo(19f, 8f)
            quadTo(20f, 8f, 20f, 9f)
            lineTo(20f, 11f)
            moveTo(3f, 19f)
            lineTo(6f, 11f)
            lineTo(21.5f, 11f)
            lineTo(18.5f, 19f)
            close()
        }
    }

    val Save: ImageVector by lazy {
        studioIcon("Save") {
            moveTo(5f, 3f)
            lineTo(16f, 3f)
            lineTo(20f, 7f)
            lineTo(20f, 19f)
            quadTo(20f, 20f, 19f, 20f)
            lineTo(5f, 20f)
            quadTo(4f, 20f, 4f, 19f)
            lineTo(4f, 4f)
            quadTo(4f, 3f, 5f, 3f)
            close()
            moveTo(8f, 3f)
            lineTo(8f, 8f)
            lineTo(15f, 8f)
            lineTo(15f, 3f)
            moveTo(7f, 20f)
            lineTo(7f, 13f)
            lineTo(17f, 13f)
            lineTo(17f, 20f)
        }
    }

    val FilePlus: ImageVector by lazy {
        studioIcon("FilePlus") {
            moveTo(14f, 3f)
            lineTo(6f, 3f)
            quadTo(5f, 3f, 5f, 4f)
            lineTo(5f, 20f)
            quadTo(5f, 21f, 6f, 21f)
            lineTo(18f, 21f)
            quadTo(19f, 21f, 19f, 20f)
            lineTo(19f, 8f)
            close()
            moveTo(14f, 3f)
            lineTo(14f, 8f)
            lineTo(19f, 8f)
            moveTo(12f, 11.5f)
            lineTo(12f, 17.5f)
            moveTo(9f, 14.5f)
            lineTo(15f, 14.5f)
        }
    }

    val Download: ImageVector by lazy {
        studioIcon("Download") {
            moveTo(12f, 4f)
            lineTo(12f, 15f)
            moveTo(7.5f, 10.5f)
            lineTo(12f, 15f)
            lineTo(16.5f, 10.5f)
            moveTo(4f, 16f)
            lineTo(4f, 19f)
            quadTo(4f, 20f, 5f, 20f)
            lineTo(19f, 20f)
            quadTo(20f, 20f, 20f, 19f)
            lineTo(20f, 16f)
        }
    }

    val Sliders: ImageVector by lazy {
        studioIcon("Sliders") {
            moveTo(5f, 20f)
            lineTo(5f, 16f)
            moveTo(5f, 12f)
            lineTo(5f, 4f)
            moveTo(3f, 14f)
            lineTo(7f, 14f)

            moveTo(12f, 20f)
            lineTo(12f, 11f)
            moveTo(12f, 7f)
            lineTo(12f, 4f)
            moveTo(10f, 9f)
            lineTo(14f, 9f)

            moveTo(19f, 20f)
            lineTo(19f, 17f)
            moveTo(19f, 13f)
            lineTo(19f, 4f)
            moveTo(17f, 15f)
            lineTo(21f, 15f)
        }
    }

    val PanelRight: ImageVector by lazy {
        studioIcon("PanelRight") {
            roundedRect(3f, 4f, 18f, 16f, 2f)
            moveTo(15f, 4f)
            lineTo(15f, 20f)
        }
    }

    val LayoutGrid: ImageVector by lazy {
        studioIcon("LayoutGrid") {
            roundedRect(3.5f, 3.5f, 7f, 7f, 1.5f)
            roundedRect(13.5f, 3.5f, 7f, 7f, 1.5f)
            roundedRect(3.5f, 13.5f, 7f, 7f, 1.5f)
            roundedRect(13.5f, 13.5f, 7f, 7f, 1.5f)
        }
    }

    val Fretboard: ImageVector by lazy {
        studioIcon("Fretboard") {
            moveTo(5f, 3f)
            lineTo(5f, 21f)
            moveTo(9.6f, 3f)
            lineTo(9.6f, 21f)
            moveTo(14.3f, 3f)
            lineTo(14.3f, 21f)
            moveTo(19f, 3f)
            lineTo(19f, 21f)
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(4f, 17f)
            lineTo(20f, 17f)
            circle(14.3f, 9.5f, 1.5f)
        }
    }

    val Piano: ImageVector by lazy {
        studioIcon(tr("Piano")) {
            roundedRect(3f, 5f, 18f, 14f, 2f)
            moveTo(6.5f, 5f)
            lineTo(6.5f, 13f)
            lineTo(8.5f, 13f)
            lineTo(8.5f, 5f)
            moveTo(7.5f, 13f)
            lineTo(7.5f, 19f)

            moveTo(11f, 5f)
            lineTo(11f, 13f)
            lineTo(13f, 13f)
            lineTo(13f, 5f)
            moveTo(12f, 13f)
            lineTo(12f, 19f)

            moveTo(15.5f, 5f)
            lineTo(15.5f, 13f)
            lineTo(17.5f, 13f)
            lineTo(17.5f, 5f)
            moveTo(16.5f, 13f)
            lineTo(16.5f, 19f)
        }
    }

    val Drum: ImageVector by lazy {
        studioIcon("Drum") {
            moveTo(4f, 10.5f)
            curveTo(4f, 7.5f, 20f, 7.5f, 20f, 10.5f)
            curveTo(20f, 13.5f, 4f, 13.5f, 4f, 10.5f)
            close()
            moveTo(4f, 10.5f)
            lineTo(4f, 17f)
            curveTo(4f, 20.5f, 20f, 20.5f, 20f, 17f)
            lineTo(20f, 10.5f)
            moveTo(8.5f, 12.7f)
            lineTo(8.5f, 18.8f)
            moveTo(15.5f, 12.7f)
            lineTo(15.5f, 18.8f)
            moveTo(5f, 3.5f)
            lineTo(14f, 9f)
            moveTo(19f, 3.5f)
            lineTo(10f, 9f)
        }
    }

    val Tuner: ImageVector by lazy {
        studioIcon("Tuner") {
            moveTo(8.5f, 3.5f)
            lineTo(8.5f, 10.5f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = false, 15.5f, 10.5f)
            lineTo(15.5f, 3.5f)
            moveTo(12f, 14f)
            lineTo(12f, 20.5f)
            moveTo(9.5f, 20.5f)
            lineTo(14.5f, 20.5f)
            moveTo(5f, 5.5f)
            quadTo(4f, 8f, 5f, 10.5f)
            moveTo(19f, 5.5f)
            quadTo(20f, 8f, 19f, 10.5f)
        }
    }

    val ZoomIn: ImageVector by lazy {
        studioIcon("ZoomIn") {
            circle(10.5f, 10.5f, 6.5f)
            moveTo(15.2f, 15.2f)
            lineTo(20.5f, 20.5f)
            moveTo(10.5f, 8f)
            lineTo(10.5f, 13f)
            moveTo(8f, 10.5f)
            lineTo(13f, 10.5f)
        }
    }

    val ZoomOut: ImageVector by lazy {
        studioIcon("ZoomOut") {
            circle(10.5f, 10.5f, 6.5f)
            moveTo(15.2f, 15.2f)
            lineTo(20.5f, 20.5f)
            moveTo(8f, 10.5f)
            lineTo(13f, 10.5f)
        }
    }

    val Sun: ImageVector by lazy {
        studioIcon("Sun") {
            circle(12f, 12f, 4f)
            moveTo(12f, 2.5f)
            lineTo(12f, 4.5f)
            moveTo(12f, 19.5f)
            lineTo(12f, 21.5f)
            moveTo(2.5f, 12f)
            lineTo(4.5f, 12f)
            moveTo(19.5f, 12f)
            lineTo(21.5f, 12f)
            moveTo(5.3f, 5.3f)
            lineTo(6.7f, 6.7f)
            moveTo(17.3f, 17.3f)
            lineTo(18.7f, 18.7f)
            moveTo(18.7f, 5.3f)
            lineTo(17.3f, 6.7f)
            moveTo(6.7f, 17.3f)
            lineTo(5.3f, 18.7f)
        }
    }

    val Moon: ImageVector by lazy {
        studioIcon("Moon") {
            moveTo(20.5f, 13.2f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 10.8f, 3.5f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = false, isPositiveArc = false, 20.5f, 13.2f)
            close()
        }
    }

    val Layers: ImageVector by lazy {
        studioIcon("Layers") {
            moveTo(12f, 3f)
            lineTo(21f, 7.5f)
            lineTo(12f, 12f)
            lineTo(3f, 7.5f)
            close()
            moveTo(3f, 12f)
            lineTo(12f, 16.5f)
            lineTo(21f, 12f)
            moveTo(3f, 16.5f)
            lineTo(12f, 21f)
            lineTo(21f, 16.5f)
        }
    }

    val Music: ImageVector by lazy {
        studioIcon("Music") {
            moveTo(9f, 17f)
            lineTo(9f, 5f)
            lineTo(20f, 3f)
            lineTo(20f, 15f)
            circle(6.5f, 17f, 2.5f)
            circle(17.5f, 15f, 2.5f)
        }
    }

    val Search: ImageVector by lazy {
        studioIcon("Search") {
            circle(10.5f, 10.5f, 7f)
            moveTo(15.6f, 15.6f)
            lineTo(21f, 21f)
        }
    }

    val CheckCircle: ImageVector by lazy {
        studioIcon("CheckCircle") {
            circle(12f, 12f, 9f)
            moveTo(8.5f, 12.2f)
            lineTo(11f, 14.8f)
            lineTo(16f, 9.5f)
        }
    }

    val Wand: ImageVector by lazy {
        studioIcon("Wand") {
            moveTo(4f, 20f)
            lineTo(15f, 9f)
            moveTo(16.5f, 2.5f)
            lineTo(16.5f, 8.5f)
            moveTo(13.5f, 5.5f)
            lineTo(19.5f, 5.5f)
            moveTo(8f, 4.5f)
            lineTo(8f, 7.5f)
            moveTo(6.5f, 6f)
            lineTo(9.5f, 6f)
            moveTo(19.5f, 11.5f)
            lineTo(19.5f, 14.5f)
            moveTo(18f, 13f)
            lineTo(21f, 13f)
        }
    }

    val AudioWaveform: ImageVector by lazy {
        studioIcon("AudioWaveform") {
            moveTo(3.5f, 9.5f)
            lineTo(3.5f, 14.5f)
            moveTo(6.9f, 6f)
            lineTo(6.9f, 18f)
            moveTo(10.3f, 3.5f)
            lineTo(10.3f, 20.5f)
            moveTo(13.7f, 7.5f)
            lineTo(13.7f, 16.5f)
            moveTo(17.1f, 5f)
            lineTo(17.1f, 19f)
            moveTo(20.5f, 10f)
            lineTo(20.5f, 14f)
        }
    }

    val Volume: ImageVector by lazy {
        studioIcon(tr("Volume")) {
            moveTo(4f, 9.5f)
            lineTo(7.5f, 9.5f)
            lineTo(12.5f, 5f)
            lineTo(12.5f, 19f)
            lineTo(7.5f, 14.5f)
            lineTo(4f, 14.5f)
            close()
            moveTo(16f, 9f)
            quadTo(18f, 12f, 16f, 15f)
            moveTo(18.5f, 6.5f)
            quadTo(21.5f, 12f, 18.5f, 17.5f)
        }
    }

    val Trash: ImageVector by lazy {
        studioIcon("Trash") {
            moveTo(4f, 6f)
            lineTo(20f, 6f)
            moveTo(9f, 6f)
            lineTo(9f, 4f)
            quadTo(9f, 3.5f, 9.5f, 3.5f)
            lineTo(14.5f, 3.5f)
            quadTo(15f, 3.5f, 15f, 4f)
            lineTo(15f, 6f)
            moveTo(6f, 6f)
            lineTo(7f, 19.5f)
            quadTo(7.1f, 20.5f, 8.1f, 20.5f)
            lineTo(15.9f, 20.5f)
            quadTo(16.9f, 20.5f, 17f, 19.5f)
            lineTo(18f, 6f)
            moveTo(10f, 10f)
            lineTo(10.3f, 16.5f)
            moveTo(14f, 10f)
            lineTo(13.7f, 16.5f)
        }
    }

    val Plus: ImageVector by lazy {
        studioIcon("Plus") {
            moveTo(12f, 5f)
            lineTo(12f, 19f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
        }
    }

    val Minus: ImageVector by lazy {
        studioIcon("Minus") {
            moveTo(5f, 12f)
            lineTo(19f, 12f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        studioIcon("ChevronUp") {
            moveTo(6f, 15f)
            lineTo(12f, 9f)
            lineTo(18f, 15f)
        }
    }

    val ChevronDown: ImageVector by lazy {
        studioIcon("ChevronDown") {
            moveTo(6f, 9f)
            lineTo(12f, 15f)
            lineTo(18f, 9f)
        }
    }

    val Close: ImageVector by lazy {
        studioIcon("Close") {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val BendCurve: ImageVector by lazy {
        studioIcon("BendCurve") {
            circle(5f, 18.5f, 1.8f)
            moveTo(6.8f, 18.5f)
            curveTo(12.5f, 18.5f, 15.5f, 13f, 16.5f, 5f)
            moveTo(13f, 8.2f)
            lineTo(16.5f, 5f)
            lineTo(19.5f, 8.5f)
        }
    }

    val Eye: ImageVector by lazy {
        studioIcon("Eye") {
            eyeShape()
            circle(12f, 12f, 3f)
        }
    }

    val EyeOff: ImageVector by lazy {
        studioIcon("EyeOff") {
            eyeShape()
            moveTo(4f, 21f)
            lineTo(20f, 3f)
        }
    }
}

private fun PathBuilder.eyeShape() {
    moveTo(2f, 12f)
    quadTo(12f, 0f, 22f, 12f)
    quadTo(12f, 24f, 2f, 12f)
    close()
}

private fun studioIcon(
    name: String,
    block: PathBuilder.() -> Unit,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        block()
    }
}.build()

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx + r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx - r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx + r, cy)
    close()
}

private fun PathBuilder.roundedRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    val cr = minOf(r, w / 2f, h / 2f)
    moveTo(x + cr, y)
    lineTo(x + w - cr, y)
    quadTo(x + w, y, x + w, y + cr)
    lineTo(x + w, y + h - cr)
    quadTo(x + w, y + h, x + w - cr, y + h)
    lineTo(x + cr, y + h)
    quadTo(x, y + h, x, y + h - cr)
    lineTo(x, y + cr)
    quadTo(x, y, x + cr, y)
    close()
}
