package com.allen.pulse.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small, consistent native vector icon set; no raster assets or icon-font fallback. */
object PulseIcons {
    private fun icon(name: String,draw: PathBuilder.()->Unit): ImageVector = ImageVector.Builder(name,24.dp,24.dp,24f,24f).apply {
        path(fill=null,stroke=SolidColor(Color.Black),strokeLineWidth=1.7f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round,pathBuilder=draw)
    }.build()
    val profiles=icon("Headphones") { moveTo(4f,14f); verticalLineTo(11f); curveTo(4f,1f,20f,1f,20f,11f); verticalLineTo(14f)
        moveTo(4f,12f); horizontalLineTo(7f); verticalLineTo(20f); horizontalLineTo(4f); close()
        moveTo(17f,12f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(17f); close() }
    val actions=icon("Actions") { moveTo(13f,3f); lineTo(5f,14f); horizontalLineTo(11f); lineTo(10f,21f); lineTo(19f,10f); horizontalLineTo(13f); close() }
    val settings=icon("Settings") { moveTo(4f,6f); horizontalLineTo(20f); moveTo(4f,12f); horizontalLineTo(20f); moveTo(4f,18f); horizontalLineTo(20f)
        moveTo(8f,4f); verticalLineTo(8f); moveTo(16f,10f); verticalLineTo(14f); moveTo(10f,16f); verticalLineTo(20f) }
    val play=icon("Media") { moveTo(8f,4f); lineTo(20f,12f); lineTo(8f,20f); close() }
    val volume=icon("Volume") { moveTo(4f,9f); horizontalLineTo(8f); lineTo(13f,5f); verticalLineTo(19f); lineTo(8f,15f); horizontalLineTo(4f); close()
        moveTo(17f,8f); curveTo(20f,10f,20f,14f,17f,16f) }
    val voice=icon("Voice") { moveTo(9f,5f); curveTo(9f,1f,15f,1f,15f,5f); verticalLineTo(11f); curveTo(15f,15f,9f,15f,9f,11f); close()
        moveTo(5f,10f); curveTo(5f,20f,19f,20f,19f,10f); moveTo(12f,18f); verticalLineTo(22f) }
    val apps=icon("Applications") { moveTo(4f,4f); horizontalLineTo(10f); verticalLineTo(10f); horizontalLineTo(4f); close()
        moveTo(14f,4f); horizontalLineTo(20f); verticalLineTo(10f); horizontalLineTo(14f); close()
        moveTo(4f,14f); horizontalLineTo(10f); verticalLineTo(20f); horizontalLineTo(4f); close()
        moveTo(14f,14f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(14f); close() }
    fun category(name: String)=when(name) { "Media"->play; "Audio"->volume; "Voice"->voice; "Applications"->apps; "Device"->settings; else->actions }
}
