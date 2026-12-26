package local.jason.qwenpaw.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** 线条图标，24×24。多数路径取自 Feather / Lucide（MIT / ISC 许可，见 README）。 */
object Icons {
    private fun line(name: String, vararg d: String, width: Float = 2f) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            d.forEach { addPath(addPathNodes(it), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) }
        }.build()
    }
    private fun solid(name: String, d: String) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(d), fill = SolidColor(Color.Black)).build()
    }

    val Menu by line("menu", "M3 8h18", "M3 17h11")
    val Edit by line("edit", "M12 4H5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-7", "M18.4 2.6a2.1 2.1 0 0 1 3 3L12 15l-4 1 1-4z")
    val More by line("more", "M5 12h.01M12 12h.01M19 12h.01", width = 2.8f)
    val Plus by line("plus", "M12 5v14M5 12h14")
    val Close by line("close", "M18 6L6 18M6 6l12 12")
    val Check by line("check", "M20 6L9 17l-5-5", width = 2.4f)
    val ArrowUp by line("arrowUp", "M12 19V5M5 12l7-7 7 7", width = 2.6f)
    val ArrowDown by line("arrowDown", "M12 5v14M19 12l-7 7-7-7")
    val Back by line("back", "M19 12H5M12 19l-7-7 7-7")
    val Right by line("right", "M9 18l6-6-6-6", width = 2.4f)
    val Down by line("down", "M6 9l6 6 6-6", width = 2.4f)
    val Stop by solid("stop", "M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z")
    val Mic by line("mic", "M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z", "M19 10v2a7 7 0 0 1-14 0v-2", "M12 19v4M8 23h8")
    val Copy by line("copy", "M11 9h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2z", "M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1")
    val TextSelect by line("text", "M12 5v14", "M8 3c2 0 4 .6 4 2 0-1.400 2-2 4-2", "M8 21c2 0 4-.6 4-2 0 1.400 2 2 4 2")
    val Settings by line("settings", "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z",
        "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z", width = 1.8f)
    val Hand by line("hand", "M18 11V6a2 2 0 0 0-4 0", "M14 10V4a2 2 0 0 0-4 0v2", "M10 10.5V6a2 2 0 0 0-4 0v8",
        "M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.800 0-4.500-.86-5.990-2.340l-3.600-3.600a2 2 0 0 1 2.830-2.820L7 15")
    val Shield by line("shield", "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z", "M9 12l2 2 4-4")
    val Alert by line("alert", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z", "M12 7v6M12 16.500v.01")
    val StopCircle by line("stopCircle", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z", "M9 9h6v6H9z")
    val Minus by line("minus", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z", "M8 12h8")
    val Lock by line("lock", "M5 11h14a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1z", "M8 11V7a4 4 0 0 1 8 0v4")
    val Camera by line("camera", "M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z", "M12 9a4 4 0 1 0 0 8 4 4 0 0 0 0-8z")
    val Photo by line("photo", "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8.500 7a1.500 1.500 0 1 0 0 3 1.500 1.500 0 0 0 0-3z", "M21 15l-5-5L5 21")
    val File by line("file", "M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z", "M13 2v7h7")
    val Film by line("film", "M4 3h16a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M7 3v18M17 3v18M2 12h20")
    val Wave by line("wave", "M3 10v4M7.500 6v12M12 3v18M16.500 7v10M21 10v4")
    val Code by line("code", "M16 18l6-6-6-6M8 6l-6 6 6 6")
    val Bulb by line("bulb", "M9 18h6M10 22h4", "M15.090 14c.18-.98.65-1.740 1.410-2.500A4.650 4.650 0 0 0 18 8 6 6 0 0 0 6 8c0 1 .23 2.230 1.500 3.500A4.610 4.610 0 0 1 8.910 14")
    val Pencil by line("pencil", "M17 3a2.830 2.830 0 1 1 4 4L7.500 20.500 2 22l1.500-5.500z")
    val Pin by line("pin", "M12 17v5", "M9 10.760a2 2 0 0 1-1.110 1.790l-1.780.9A2 2 0 0 0 5 15.240V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.110-1.790l-1.780-.9A2 2 0 0 1 15 10.760V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z")
    val Folder by line("folder", "M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z")
    val Archive by line("archive", "M21 8v13H3V8", "M1 3h22v5H1z", "M10 12h4")
    val Trash by line("trash", "M3 6h18", "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2")
    val Filter by line("filter", "M4 7h16M7 12h10M10 17h4")
    val Sliders by line("sliders", "M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6")
    val Wrench by line("wrench", "M14.700 6.300a1 1 0 0 0 0 1.400l1.600 1.600a1 1 0 0 0 1.400 0l3.770-3.770a6 6 0 0 1-7.940 7.940l-6.910 6.910a2.120 2.120 0 0 1-3-3l6.910-6.910a6 6 0 0 1 7.940-7.940l-3.760 3.760z")
    val Spark by line("spark", "M13 2L3 14h9l-1 8 10-12h-9z")
    val Nodes by line("nodes", "M18 2a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM6 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM18 16a3 3 0 1 0 0 6 3 3 0 0 0 0-6z", "M8.590 13.510l6.830 3.980M15.410 6.510l-6.820 3.980")
    val Clock by line("clock", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z", "M12 6v6l4 2")
    val Chart by line("chart", "M12 20V10M18 20V4M6 20v-4")
    val Play by line("play", "M6 3l14 9-14 9z")
    val Pause by line("pause", "M8 4v16M16 4v16")
    val Refresh by line("refresh", "M23 4v6h-6", "M20.490 15a9 9 0 1 1-2.120-9.360L23 10")
    val Share by line("share", "M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8", "M16 6l-4-4-4 4M12 2v13")
    val Search by line("search", "M11 3a8 8 0 1 0 0 16 8 8 0 0 0 0-16z", "M21 21l-4.350-4.350")
}
