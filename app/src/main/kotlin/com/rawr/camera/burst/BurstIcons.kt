package com.rawr.camera.burst

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The burst viewer's icons: Material's outlined set (Apache License 2.0, The Android Open Source Project), as ui/icons. */
internal object BurstIcons {
    val Back = icon("M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    val Previous = icon("M17.59,18L19,16.59 14.42,12 19,7.41 17.59,6l-6,6zM11,18l1.41,-1.41L7.83,12l4.58,-4.59L11,6l-6,6z")
    val Next = icon("M6.41,6L5,7.41 9.58,12 5,16.59 6.41,18l6,-6zM13,6l-1.41,1.41L16.17,12l-4.58,4.59L13,18l6,-6z")
    val FrameBack = icon("M15.41,7.41L14,6l-6,6 6,6 1.41,-1.41L10.83,12z")
    val FrameNext = icon("M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")
    val Delete = icon("M16,9v10H8V9h8m-1.5,-6h-5l-1,1H5v2h14V4h-3.5l-1,-1zM18,7H6v12c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7z")
    val Edit = icon("M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z")
    val Dng = icon("M18,15v3H6v-3H4v3c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2v-3h-2zM17,11l-1.41,-1.41L13,12.17V4h-2v8.17L8.41,9.59 7,11l5,5 5,-5z")
    val Jpg = icon("M19,5v14H5V5h14m0,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM14.14,11.86l-3,3.87L9,13.14 6,17h12l-3.86,-5.14z")

    private fun icon(path: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black)).build()
}
