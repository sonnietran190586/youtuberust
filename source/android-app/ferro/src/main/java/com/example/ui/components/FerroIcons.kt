package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

/** Icons the owner supplied. Drawn black; `Icon` tints them. */
object FerroIcons {
    val Record: ImageVector by lazy {
        ImageVector.Builder("Record", 24.dp, 24.dp, 60f, 60f).apply {
            // its rings are hairlines as drawn; made as heavy as the icons beside it, and a little smaller for that to fit
            group(scaleX = 0.94f, scaleY = 0.94f, pivotX = 30f, pivotY = 30f) {
                listOf(
                    "M30,0C13.431,0 0,13.431 0,30C0,46.569 13.431,60 30,60C46.569,60 60,46.569 60,30C59.981,13.439 46.561,0.019 30,0ZM30,58C14.536,58 2,45.464 2,30C2,14.536 14.536,2 30,2C45.464,2 58,14.536 58,30C57.982,45.457 45.457,57.982 30,58Z",
                    "M30,19C23.925,19 19,23.925 19,30C19,36.075 23.925,41 30,41C36.075,41 41,36.075 41,30C40.993,23.928 36.072,19.007 30,19ZM30,39C25.029,39 21,34.971 21,30C21,25.029 25.029,21 30,21C34.971,21 39,25.029 39,30C38.994,34.968 34.968,38.994 30,39Z",
                    "M30,26C27.791,26 26,27.791 26,30C26,32.209 27.791,34 30,34C32.209,34 34,32.209 34,30C34,27.791 32.209,26 30,26ZM30,32C28.895,32 28,31.105 28,30C28,28.895 28.895,28 30,28C31.105,28 32,28.895 32,30C32,31.105 31.105,32 30,32Z",
                ).forEach { addPath(addPathNodes(it), fill = SolidColor(Color.Black), stroke = SolidColor(Color.Black), strokeLineWidth = 2f) }
                // the shine, well inside the rim so it stays readable at icon size
                addPath(addPathNodes("M39.86,11.46A21,21 0 0 1 51.00,30.00M30.00,9.00A21,21 0 0 1 33.29,9.26M23.51,49.97A21,21 0 0 1 9.32,33.65M32.20,50.88A21,21 0 0 1 27.80,50.88M30.00,14.00A16,16 0 0 1 44.13,22.49M45.59,26.40A16,16 0 0 1 46.00,30.00"), stroke = SolidColor(Color.Black), strokeLineWidth = 3.4f, strokeLineCap = StrokeCap.Round)
            }
        }.build()
    }

    val Equalizer: ImageVector by lazy {
        ImageVector.Builder("Equalizer", 24.dp, 24.dp, 48f, 48f).apply {
            addPath(addPathNodes("M13.12,11.77V36.23M8.8,16.83V31.17M4.5,21.47V26.53M17.46,16.83V31.17M21.95,21.47V26.53M34.67,11.77V36.23M30.36,16.83V31.17M26.05,21.47V26.53M39.01,16.83V31.17M43.5,21.47V26.53"), stroke = SolidColor(Color.Black), strokeLineWidth = 2.6f, strokeLineCap = StrokeCap.Round)
        }.build()
    }

    /** The turning arrow: half a turn clockwise, then eased back until its tip is on the icon's middle line. */
    val Rotate: ImageVector by lazy {
        ImageVector.Builder("Rotate", 24.dp, 24.dp, 24f, 24f).apply {
            group(rotate = 151.2f, pivotX = 12f, pivotY = 12f) {
                addPath(
                    addPathNodes(
                        "M15.55,5.55L11,1v3.07C7.06,4.56 4,7.92 4,12s3.05,7.44 7,7.93v-2.02c-2.84,-0.48 -5,-2.94 -5,-5.91s2.16,-5.43 5,-5.91L11,10l4.55,-4.45z" +
                            "M19.93,11c-0.17,-1.39 -0.72,-2.73 -1.62,-3.89l-1.42,1.42c0.54,0.75 0.88,1.6 1.02,2.47h2.02zM13,17.9v2.02c1.39,-0.17 2.74,-0.71 3.9,-1.61l-1.44,-1.44c-0.75,0.54 -1.59,0.89 -2.46,1.03zM16.89,15.48l1.42,1.41c0.9,-1.16 1.45,-2.5 1.62,-3.89h-2.02c-0.14,0.87 -0.48,1.72 -1.02,2.48z"
                    ),
                    fill = SolidColor(Color.Black)
                )
            }
        }.build()
    }
}
