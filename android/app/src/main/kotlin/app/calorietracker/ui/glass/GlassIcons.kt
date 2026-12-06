package app.calorietracker.ui.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.unit.dp

/**
 * A few line icons drawn here, so the app needs no icon library. 24×24 grid, 2-unit round strokes;
 * Icon(tint = …) recolours them.
 */
object GlassIcons {
    private fun icon(
        name: String,
        width: Float = 2f,
        block: PathBuilder.() -> Unit,
    ): ImageVector =
        ImageVector
            .Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                pathData = PathData(block),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()

    private fun PathBuilder.circle(
        cx: Float,
        cy: Float,
        r: Float,
    ) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - r, cy)
        close()
    }

    val Today =
        icon("today") {
            moveTo(6f, 5f)
            horizontalLineTo(18f)
            quadTo(20f, 5f, 20f, 7f)
            verticalLineTo(18f)
            quadTo(20f, 20f, 18f, 20f)
            horizontalLineTo(6f)
            quadTo(4f, 20f, 4f, 18f)
            verticalLineTo(7f)
            quadTo(4f, 5f, 6f, 5f)
            close()
            moveTo(4f, 10f)
            horizontalLineTo(20f)
            moveTo(8.5f, 3f)
            verticalLineTo(7f)
            moveTo(15.5f, 3f)
            verticalLineTo(7f)
            moveTo(8f, 14.5f)
            horizontalLineTo(10f)
        }

    val Trend =
        icon("trend") {
            moveTo(4f, 18f)
            lineTo(9f, 12.5f)
            lineTo(13f, 15.5f)
            lineTo(20f, 7.5f)
            moveTo(15f, 7.5f)
            horizontalLineTo(20f)
            verticalLineTo(12.5f)
        }

    val Sliders =
        icon("sliders") {
            moveTo(4f, 7f)
            horizontalLineTo(13f)
            moveTo(19f, 7f)
            horizontalLineTo(20f)
            circle(16f, 7f, 2.5f)
            moveTo(4f, 17f)
            horizontalLineTo(5f)
            moveTo(11f, 17f)
            horizontalLineTo(20f)
            circle(8f, 17f, 2.5f)
        }

    val Plus =
        icon("plus", width = 2.4f) {
            moveTo(12f, 5f)
            verticalLineTo(19f)
            moveTo(5f, 12f)
            horizontalLineTo(19f)
        }

    val Back =
        icon("back", width = 2.4f) {
            moveTo(15f, 5f)
            lineTo(8f, 12f)
            lineTo(15f, 19f)
        }

    val Forward =
        icon("forward", width = 2.4f) {
            moveTo(9f, 5f)
            lineTo(16f, 12f)
            lineTo(9f, 19f)
        }

    val More =
        icon("more", width = 2.6f) {
            circle(6f, 12f, 0.6f)
            circle(12f, 12f, 0.6f)
            circle(18f, 12f, 0.6f)
        }

    val Search =
        icon("search") {
            circle(11f, 11f, 6f)
            moveTo(15.5f, 15.5f)
            lineTo(20f, 20f)
        }

    val Close =
        icon("close", width = 2.2f) {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
}
