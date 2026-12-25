package com.tara.browser.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * A few outline glyphs from the Tara chrome that are not part of
 * material-icons-core: the archive box, the spaces/laptop button, the pages
 * button and a chevron.
 */
object TaraIcons {
    val Archive: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraArchive",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4.2f, 7.8f)
                horizontalLineTo(19.8f)
                moveTo(5.8f, 7.8f)
                verticalLineTo(17.6f)
                quadTo(5.8f, 19.2f, 7.4f, 19.2f)
                horizontalLineTo(16.6f)
                quadTo(18.2f, 19.2f, 18.2f, 17.6f)
                verticalLineTo(7.8f)
                moveTo(9.8f, 11.6f)
                horizontalLineTo(14.2f)
            }
        }.build()
    }

    val Laptop: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraLaptop",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5.2f, 6.4f)
                horizontalLineTo(18.8f)
                quadTo(20f, 6.4f, 20f, 7.6f)
                verticalLineTo(14.8f)
                horizontalLineTo(4f)
                verticalLineTo(7.6f)
                quadTo(4f, 6.4f, 5.2f, 6.4f)
                close()
                moveTo(2.6f, 18.2f)
                horizontalLineTo(21.4f)
            }
        }.build()
    }

    val Pages: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraPages",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Two stacked pages.
                moveTo(8.4f, 4.6f)
                horizontalLineTo(18.4f)
                quadTo(19.4f, 4.6f, 19.4f, 5.6f)
                verticalLineTo(15.2f)
                moveTo(5.6f, 7.8f)
                horizontalLineTo(14.4f)
                quadTo(15.4f, 7.8f, 15.4f, 8.8f)
                verticalLineTo(18.4f)
                quadTo(15.4f, 19.4f, 14.4f, 19.4f)
                horizontalLineTo(5.6f)
                quadTo(4.6f, 19.4f, 4.6f, 18.4f)
                verticalLineTo(8.8f)
                quadTo(4.6f, 7.8f, 5.6f, 7.8f)
                close()
            }
        }.build()
    }

    val Shield: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraShield",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3.6f)
                lineTo(18.6f, 6f)
                verticalLineTo(11.4f)
                curveTo(18.6f, 15.4f, 15.9f, 18.6f, 12f, 20.2f)
                curveTo(8.1f, 18.6f, 5.4f, 15.4f, 5.4f, 11.4f)
                verticalLineTo(6f)
                close()
            }
        }.build()
    }

    val Appearance: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraAppearance",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3.8f)
                arcTo(8.2f, 8.2f, 0f, true, true, 11.99f, 3.8f)
                close()
                moveTo(12f, 14.2f)
                verticalLineTo(14.2f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 7.2f)
                arcTo(4.8f, 4.8f, 0f, true, true, 11.99f, 7.2f)
                close()
            }
        }.build()
    }

    val Globe: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraGlobe",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3.2f, 12f)
                arcTo(8.8f, 8.8f, 0f, true, true, 20.8f, 12f)
                arcTo(8.8f, 8.8f, 0f, true, true, 3.2f, 12f)
                close()
                moveTo(12f, 3.2f)
                arcTo(4.2f, 8.8f, 0f, true, true, 12f, 20.8f)
                arcTo(4.2f, 8.8f, 0f, true, true, 12f, 3.2f)
                close()
                moveTo(3.6f, 12f)
                horizontalLineTo(20.4f)
            }
        }.build()
    }

    val Download: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraDownload",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 4f)
                verticalLineTo(14.6f)
                moveTo(7.6f, 10.4f)
                lineTo(12f, 14.8f)
                lineTo(16.4f, 10.4f)
                moveTo(4.8f, 19.2f)
                horizontalLineTo(19.2f)
            }
        }.build()
    }

    val Puzzle: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraPuzzle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Puzzle piece: top knob, right knob, bottom-right notch.
                moveTo(9.6f, 7.6f)
                verticalLineTo(6.2f)
                arcTo(2.4f, 2.4f, 0f, true, true, 14.4f, 6.2f)
                verticalLineTo(7.6f)
                horizontalLineTo(17.6f)
                quadTo(18.8f, 7.6f, 18.8f, 8.8f)
                verticalLineTo(11.4f)
                horizontalLineTo(20f)
                arcTo(2.2f, 2.2f, 0f, true, true, 20f, 15.8f)
                horizontalLineTo(18.8f)
                verticalLineTo(18.6f)
                quadTo(18.8f, 19.8f, 17.6f, 19.8f)
                horizontalLineTo(6.4f)
                quadTo(5.2f, 19.8f, 5.2f, 18.6f)
                verticalLineTo(8.8f)
                quadTo(5.2f, 7.6f, 6.4f, 7.6f)
                close()
            }
        }.build()
    }

    val Bookmark: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraBookmark",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6.8f, 4.2f)
                horizontalLineTo(17.2f)
                verticalLineTo(20f)
                lineTo(12f, 16.2f)
                lineTo(6.8f, 20f)
                close()
            }
        }.build()
    }

    val BookmarkFilled: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraBookmarkFilled",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
            ) {
                moveTo(6.8f, 4.2f)
                horizontalLineTo(17.2f)
                verticalLineTo(20f)
                lineTo(12f, 16.2f)
                lineTo(6.8f, 20f)
                close()
            }
        }.build()
    }

    val ChevronRight: ImageVector by lazy {
        ImageVector.Builder(
            name = "TaraChevronRight",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9.5f, 5.5f)
                lineTo(16f, 12f)
                lineTo(9.5f, 18.5f)
            }
        }.build()
    }
}
