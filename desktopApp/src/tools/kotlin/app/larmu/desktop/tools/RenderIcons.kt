package app.larmu.desktop.tools

import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import java.io.File

/**
 * Build-time icon renderer (plan §6 아이콘): the dawn-bell SVG of design/icon to PNGs of each size with Skia — no outside SVG tool.
 * Args: the SVG, the output directory, then the sizes.
 */
fun main(args: Array<String>) {
    val svg = File(args[0]).readBytes()
    val out = File(args[1]).apply { mkdirs() }
    for (size in args.drop(2).map { it.toInt() }) {
        val dom = SVGDOM(Data.makeFromBytes(svg))
        dom.setContainerSize(size.toFloat(), size.toFloat())
        val surface = Surface.makeRasterN32Premul(size, size)
        dom.render(surface.canvas)
        val png = requireNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)) { "PNG encoding failed" }
        File(out, "larmu-$size.png").writeBytes(png.bytes)
    }
}
