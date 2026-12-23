package com.autopilot.obd.ui.opening

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The opening animation: a heartbeat line becomes a road, a car drives off under the current sky, and the car and
 * the line fold into the CarReadout logo.
 *
 * Each frame depends only on the time given to [draw]. Ported from docs/opening-animation/preview.html, which can
 * step through it in a browser. Coordinates are a 390 x 844 stage, scaled to fit and centred; the scenery is drawn
 * past the stage to fill any screen. The car and logo use the 108-unit space of ic_launcher_foreground.xml.
 */
class OpeningScene {

    private class Palette(
        val sky: IntArray, val hills: IntArray, val orb: Int, val glow: Int,
        val orbFrom: Float, val orbTo: Float, val orbR: Float,
        val stars: Float, val beam: Float, val road: Int, val near: Int,
    )

    private fun palette(time: SkyTime) = when (time) {
        SkyTime.MORNING -> MORNING
        SkyTime.DAY -> DAY
        SkyTime.EVENING -> EVENING
        SkyTime.NIGHT -> NIGHT
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val path = Path()

    private val roof = PathParser.createPathFromPathData(ROOF)
    private val body = PathParser.createPathFromPathData("$ROOF C87.5,54.4 87.7,56.6 87.3,58.6 C87.1,59.5 86.4,59.8 85.4,59.8 L43.4,59.8 C41.6,59.8 41,59 40.9,57.6 C40.8,55.8 41.2,54 42.5,53.2 Z")
    private val glass = PathParser.createPathFromPathData("M50.4,50.7 C52.2,48.7 53.9,47.1 55.8,46.4 C59.6,45 66.4,45 70.2,46.1 C72.2,46.8 73.9,47.9 75.4,49.2 C75.2,50.2 74.6,50.6 73.6,50.7 Z")
    private val lamp = PathParser.createPathFromPathData("M79.8,54.8 L85.6,55.1 L85.2,56.6 L81.4,56.6 Z")
    private val seams = PathParser.createPathFromPathData("M62,51 L62.3,58.6 M74,51 Q74.4,54.5 72.6,58.6 M53.6,51 Q53.4,53 55.6,55")
    private val tail = PathParser.createPathFromPathData("M41.6,54.1 L44.8,53.6 L44.2,55.4 L41,55.7 Z")
    private val stone = PathParser.createPathFromPathData("M-8.5,0 L-8.5,-17.5 A8.5,8.5 0 0 1 8.5,-17.5 L8.5,0 Z")
    private val paint = LinearGradient(0f, 44f, 0f, 60f, intArrayOf(0xFF7FD0FF.toInt(), 0xFF2D6BFF.toInt(), 0xFF1A37B8.toInt()), floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP)
    private val logoBlue = LinearGradient(logoX(30f), logoY(34f), logoX(80f), logoY(78f), intArrayOf(0xFF5CC8FF.toInt(), 0xFF2D6BFF.toInt(), 0xFF4A5CF6.toInt()), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
    private val cLine = FloatArray(C_SHAPE.size) { if (it % 2 == 0) logoX(C_SHAPE[it]) else logoY(C_SHAPE[it]) }
    private val pulseLine = FloatArray(PULSE.size)
    private val tip = FloatArray(2)

    /** [greeting] may hold two lines. [t] is in seconds, from 0 to [END]. */
    fun draw(c: Canvas, width: Float, height: Float, t: Float, time: SkyTime, greeting: String, brand: String) {
        if (width <= 0f || height <= 0f) return
        val scale = min(width / W, height / H)
        val sideX = (width / scale - W) / 2
        val sideY = (height / scale - H) / 2
        c.withSave {
            c.scale(scale, scale)
            c.translate(sideX, sideY)
            stage(c, t.coerceIn(0f, END), palette(time), time == SkyTime.NIGHT, -sideX, W + sideX, -sideY, H + sideY, greeting, brand)
        }
    }

    private fun stage(c: Canvas, t: Float, p: Palette, moon: Boolean, left: Float, right: Float, top: Float, bottom: Float, greeting: String, brand: String) {
        val light = inOut(seg(t, .5f, 1.25f))        // the world lights up
        val fold = inOut(seg(t, 2.55f, 3.15f))       // the car folds into the logo
        val world = 1 - inOut(seg(t, 2.45f, 2.85f))  // scenery leaves first, so the logo forms on clear ground
        val dist = max(0f, t - .55f) * 330

        rect(c, left, top, right, bottom, DARK)
        if (world > 0 && light > 0) scenery(c, t, p, moon, light, world, dist, left, right, top, bottom)

        val s = mix(4.5f, LOGO_SCALE, fold)
        val enter = mix(left - 330, 188f, out(seg(t, .55f, 1.5f))) + 10 * sin(t * 1.3f)
        val x = mix(enter, logoX(64f), fold)
        val y = mix(GROUND + 7, logoY(62.6f), fold)
        if (t > .5f) c.withSave {
            c.translate(x, y); c.scale(s, s); c.translate(-64f, -62.6f)
            car(c, t, p, light, fold, world, dist)
        }

        heartbeat(c, t, light, fold, left, right)

        val close = inOut(seg(t, 2.72f, 3.25f))
        if (close > 0) {
            line.shader = logoBlue; line.alpha = 255; line.strokeWidth = 10.6f * LOGO_SCALE
            strokePart(c, cLine, close)
            line.shader = null
            // The car and the pulse lie on top of the C, as in the logo.
            c.withSave { c.translate(x, y); c.scale(s, s); c.translate(-64f, -62.6f); logoCar(c, fold) }
            stroke(PULSE_END, fold, 2.2f * LOGO_SCALE)
            strokePart(c, pulseLine, 1f)
        }
        words(c, t, greeting, brand)
    }

    private fun scenery(c: Canvas, t: Float, p: Palette, moon: Boolean, light: Float, world: Float, dist: Float, left: Float, right: Float, top: Float, bottom: Float) {
        fun lit(color: Int) = alpha(blend(DARK, color, light), world)

        gradientRect(c, left, top, right, GROUND, 0f, GROUND, IntArray(4) { blend(DARK, p.sky[it], light) }, SKY_STOPS, world)

        val shine = max(p.stars, (1 - light) * .8f) * seg(t, .3f, .7f)
        if (shine > 0) for (i in 0 until 70) {
            val h = random(i + 91)
            val r = .4f + random(i + 7) * .9f
            fill.color = alpha(WHITE, (world * shine * (.4f + .6f * r) * (1 - h * .77f)).coerceIn(0f, 1f))
            c.drawCircle(mix(left, right, random(i + 1)), mix(top, 400f, h), r, fill)
        }

        // Sun or moon. In the evening it goes down instead of up.
        val ox = 268f
        val oy = mix(p.orbFrom, p.orbTo, out(seg(t, .6f, 2.6f)))
        fill.shader = RadialGradient(ox, oy, 230f, intArrayOf(alpha(p.glow, .75f * light), alpha(p.glow, .25f * light), alpha(p.glow, 0f)), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = (world * 255).toInt()
        c.drawRect(ox - 230, max(top, oy - 230), ox + 230, GROUND, fill)
        fill.shader = null
        fill.color = alpha(p.orb, world * light)
        c.drawCircle(ox, oy, p.orbR, fill)
        if (moon) {
            fill.color = alpha(0xFF829BD7.toInt(), .35f * world * light)
            c.drawCircle(ox - 7, oy - 4, 5f, fill); c.drawCircle(ox + 6, oy + 6, 4f, fill); c.drawCircle(ox + 5, oy - 9, 2.6f, fill)
        }

        hills(c, 1, dist * .05f, GROUND - 88, 46f, 92f, lit(p.hills[0]), left, right)
        hills(c, 2, dist * .13f, GROUND - 40, 30f, 66f, lit(p.hills[1]), left, right)
        val near = lit(p.hills[2])
        hills(c, 3, dist * .32f, GROUND - 13, 9f, 48f, near, left, right)
        // One path for all trees: overlapping see-through circles would show while the world fades.
        along(74f, dist * .32f, 40f, left, right) { x, i -> if (random(i + 3) > .3f) tree(x + random(i) * 40, 26 + random(i + 50) * 26) }
        fill.color = near
        c.drawPath(trees, fill)
        trees.rewind()

        rect(c, left, GROUND, right, GROUND + 74, lit(p.road))
        val dash = alpha(WHITE, .55f * light * world)
        along(92f, dist * 1.12f, 60f, left, right) { x, _ -> rect(c, x, GROUND + 38, x + 46, GROUND + 41, dash) }
        gradientRect(c, left, GROUND + 74, right, bottom, GROUND + 74, bottom, intArrayOf(blend(DARK, p.near, light), DARK), null, world)

        // The yellow-topped milestone of Indian highways.
        along(520f, dist - 420, 40f, left, right) { x, _ ->
            c.withSave {
                c.translate(x, GROUND + 1)
                fill.color = alpha(0xFFEEF1F5.toInt(), light * world); c.drawPath(stone, fill)
                c.clipPath(stone); rect(c, -8.5f, -26f, 8.5f, -15f, alpha(0xFFF4B62C.toInt(), light * world))
            }
        }

        // Grass rooted in the verge, rushing past.
        path.rewind()
        val b = GROUND + 77
        along(9f, dist * 1.9f, 30f, left, right) { x, i ->
            val h = 12 + random(i + 9) * 13 + 7 * sin(i * .37f)
            val lean = -5 - random(i) * 7
            path.moveTo(x - 3.5f, b); path.quadTo(x - 1, b - h * .6f, x + lean, b - h); path.quadTo(x + 3, b - h * .5f, x + 4.5f, b); path.close()
        }
        fill.color = lit(p.near)
        c.drawPath(path, fill)
    }

    private val trees = Path()

    private fun tree(x: Float, s: Float) {
        val y = GROUND - 6
        trees.addRect(x - s * .05f, y - s * .45f, x + s * .05f, y + s * .01f, Path.Direction.CW)
        trees.addCircle(x, y - s * .78f, s * .3f, Path.Direction.CW)
        trees.addCircle(x - s * .24f, y - s * .6f, s * .23f, Path.Direction.CW)
        trees.addCircle(x + s * .25f, y - s * .57f, s * .22f, Path.Direction.CW)
        trees.addCircle(x + s * .03f, y - s * .5f, s * .25f, Path.Direction.CW)
    }

    private fun hills(c: Canvas, layer: Int, scroll: Float, base: Float, height: Float, length: Float, color: Int, left: Float, right: Float) {
        path.rewind(); path.moveTo(left, GROUND + 2)
        var x = left
        while (x < right + 3) {
            val u = (x + scroll) / length + layer * 11
            path.lineTo(x, base - height * (.55f * sin(u) + .3f * sin(u * 2.13f + 1) + .15f * sin(u * 4.7f)))
            x += 3
        }
        path.lineTo(right + 3, GROUND + 2); path.close()
        fill.color = color
        c.drawPath(path, fill)
    }

    private fun car(c: Canvas, t: Float, p: Palette, light: Float, fold: Float, world: Float, dist: Float) {
        val solid = 1 - fold
        if (world > 0) {
            path.rewind(); path.moveTo(85.4f, 55.2f); path.lineTo(140f, 50.5f); path.lineTo(140f, 64f); path.lineTo(85.2f, 56.6f); path.close()
            fill.shader = LinearGradient(85f, 0f, 140f, 0f, alpha(BEAM, p.beam), alpha(BEAM, 0f), Shader.TileMode.CLAMP)
            fill.alpha = (world * 255).toInt()
            c.drawPath(path, fill)
            fill.shader = null
            fill.color = alpha(BLACK, .38f * world)
            c.drawOval(39f, 61.8f, 89f, 64f, fill)
        }
        c.withSave {
            c.translate(0f, sin(t * 17) * .16f * solid * light)
            if (solid > 0) {
                fill.shader = paint; fill.alpha = (solid * 255).toInt(); c.drawPath(body, fill); fill.shader = null
                fill.color = alpha(0xFF0C1738.toInt(), solid); c.drawPath(glass, fill)
                c.withSave { // a reflection slides over the windows
                    c.clipPath(glass)
                    val sx = 40 + (dist * .09f) % 60
                    path.rewind(); path.moveTo(sx, 51f); path.lineTo(sx + 5, 44f); path.lineTo(sx + 9, 44f); path.lineTo(sx + 4, 51f); path.close()
                    fill.color = alpha(0xFFBEDCFF.toInt(), .28f * solid); c.drawPath(path, fill)
                }
                stroke(0xFF2D6BFF.toInt(), solid, .9f); c.drawLine(62.6f, 45f, 62f, 51f, line)
                stroke(0xFF08123C.toInt(), .45f * solid, .3f); c.drawPath(seams, line)
                stroke(INK, solid, .55f); c.drawLine(63.6f, 53f, 65.6f, 53f, line)
                fill.color = alpha(0xFFFF5252.toInt(), solid); c.drawPath(tail, fill)
                fill.color = alpha(0xFF0A1130.toInt(), solid)
                for (x in WHEELS) { c.drawArc(x - 4.5f, 54.4f, x + 4.5f, 63.4f, 180f, 180f, true, fill); c.drawRect(x - 4.5f, 58.9f, x + 4.5f, 59.9f, fill) }
            }
            stroke(INK, mix(.55f, 1f, fold), mix(.5f, 2.4f, fold)); c.drawPath(roof, line)
            stroke(INK, fold, 1.4f); c.drawLine(61.5f, 51.9f, 77f, 50.6f, line)
            fill.color = blend(0xFFFFF3CF.toInt(), INK, fold); c.drawPath(lamp, fill)
        }
        if (solid > 0) for (x in WHEELS) c.withSave {
            c.translate(x, 59.1f); c.rotate(dist * .11f * 57.2958f)
            fill.color = alpha(0xFF0A0D16.toInt(), solid); c.drawCircle(0f, 0f, 3.6f, fill)
            fill.color = alpha(0xFFC9D4EA.toInt(), solid); c.drawCircle(0f, 0f, 2.3f, fill)
            stroke(0xFF39435E.toInt(), solid, .6f)
            repeat(5) { c.rotate(72f); c.drawLine(0f, .4f, 0f, 2.1f, line) }
        }
    }

    private fun logoCar(c: Canvas, fold: Float) {
        stroke(INK, fold, 2.4f); c.drawPath(roof, line)
        stroke(INK, fold, 1.4f); c.drawLine(61.5f, 51.9f, 77f, 50.6f, line)
        fill.color = alpha(INK, fold); c.drawPath(lamp, fill)
    }

    /** The line that starts as a heartbeat, lies down as the road edge and ends as the pulse of the logo. */
    private fun heartbeat(c: Canvas, t: Float, light: Float, fold: Float, left: Float, right: Float) {
        val traced = seg(t, .05f, .6f)
        if (traced <= 0) return
        val flat = inOut(seg(t, .5f, .8f))
        for (i in 0 until PULSE.size / 2) {
            val bigX = when (i) { 0 -> left - 20; PULSE.size / 2 - 1 -> right + 20; else -> START_X[i] }
            pulseLine[2 * i] = mix(bigX, logoX(PULSE[2 * i]), fold)
            pulseLine[2 * i + 1] = mix(GROUND + START_Y[i] * (1 - flat), logoY(PULSE[2 * i + 1]), fold)
        }
        val width = mix(mix(3.2f, 1.6f, flat), 2.2f * LOGO_SCALE, fold)
        // Two wide faint strokes make the glow; blur filters are slow or missing on older phones.
        val glow = max(1 - light, 0f)
        if (glow > 0) {
            stroke(0xFF2D6BFF.toInt(), .13f * glow, width + 13); strokePart(c, pulseLine, traced)
            stroke(0xFF2D6BFF.toInt(), .28f * glow, width + 6); strokePart(c, pulseLine, traced)
        }
        stroke(blend(0xFF8FB4FF.toInt(), PULSE_END, fold), mix(mix(1f, .5f, light), 1f, fold), width)
        strokePart(c, pulseLine, traced)
        if (traced < 1) { fill.color = WHITE; c.drawCircle(tip[0], tip[1], 4f, fill) }
    }

    private fun words(c: Canvas, t: Float, greeting: String, brand: String) {
        val gone = seg(t, 2.5f, 2.75f)
        if (gone < 1) greeting.split('\n').forEachIndexed { i, words ->
            val k = out(seg(t, 1f + i * .13f, 1.5f + i * .13f))
            if (k <= 0) return@forEachIndexed
            text.color = alpha(WHITE, k * (1 - gone)); text.textSize = 46f
            text.letterSpacing = if (words.all { it.code < 128 }) -.026f else 0f // Devanagari letters must stay joined
            c.drawText(words, W / 2, 232 + i * 54 + (1 - k) * 22 - gone * 10, text)
        }
        val k = out(seg(t, 3f, 3.4f))
        if (k > 0) {
            text.color = alpha(INK, k); text.textSize = 30f; text.letterSpacing = -.02f
            c.drawText(brand, W / 2, 520 + (1 - k) * 10, text)
        }
    }

    // ---- small helpers

    private fun stroke(color: Int, a: Float, width: Float) { line.color = alpha(color, a); line.strokeWidth = width }

    private fun rect(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) { fill.color = color; c.drawRect(l, t, r, b, fill) }

    private fun gradientRect(c: Canvas, l: Float, t: Float, r: Float, b: Float, from: Float, to: Float, colors: IntArray, stops: FloatArray?, a: Float) {
        fill.shader = LinearGradient(0f, from, 0f, to, colors, stops, Shader.TileMode.CLAMP)
        fill.alpha = (a * 255).toInt()
        c.drawRect(l, t, r, b, fill)
        fill.shader = null
    }

    /** Draws the first [part] (0 to 1) of the points x0, y0, x1, y1, ... and leaves the end point in [tip]. */
    private fun strokePart(c: Canvas, pts: FloatArray, part: Float) {
        var total = 0f
        for (i in 2 until pts.size step 2) total += hypot(pts[i] - pts[i - 2], pts[i + 1] - pts[i - 1])
        var rest = total * part
        path.rewind(); path.moveTo(pts[0], pts[1]); tip[0] = pts[0]; tip[1] = pts[1]
        var i = 2
        while (i < pts.size && rest > 0) {
            val length = hypot(pts[i] - pts[i - 2], pts[i + 1] - pts[i - 1])
            val f = if (length > 0) min(1f, rest / length) else 1f
            tip[0] = mix(pts[i - 2], pts[i], f); tip[1] = mix(pts[i - 1], pts[i + 1], f)
            path.lineTo(tip[0], tip[1])
            rest -= length; i += 2
        }
        c.drawPath(path, line)
    }

    /** Calls [draw] for each object of an endless row that is on screen; its number stays the same as it moves. */
    private inline fun along(gap: Float, scroll: Float, margin: Float, left: Float, right: Float, draw: (Float, Int) -> Unit) {
        var i = floor((scroll + left - margin) / gap).toInt()
        while (i * gap - scroll < right + margin) { draw(i * gap - scroll, i); i++ }
    }

    companion object {
        const val END = 3.8f

        private const val W = 390f
        private const val H = 844f
        private const val GROUND = 612f
        private const val LOGO_SCALE = 2.05f

        private const val WHITE = -1
        private const val BLACK = 0xFF000000.toInt()
        /** Same as opening_background in colors.xml, so the system's start screen runs into the first frame. */
        private const val DARK = 0xFF03060F.toInt()
        private const val INK = 0xFFEEF3FF.toInt()
        private const val BEAM = 0xFFFFF0C8.toInt()
        private const val PULSE_END = 0xFFB9CFFF.toInt()

        private const val ROOF = "M42.5,53.2 C47,51.4 50,47 54.6,45 C59,43.2 66.5,43.1 71,44.6 C73.6,45.5 75.6,47 77.6,48.4 C81.8,48.8 85.2,49.9 86.6,52.6"
        private val PULSE = floatArrayOf(41f, 59.5f, 50.6f, 59.5f, 52.4f, 62.2f, 56f, 52.4f, 59.7f, 66f, 63.8f, 57.4f, 65.6f, 59.5f, 75.2f, 59.5f)
        private val C_SHAPE = floatArrayOf(76.5f, 39.6f, 68.6f, 31.4f, 49.4f, 31.4f, 31f, 49f, 31f, 59.4f, 47.6f, 76.6f, 67.2f, 76.6f, 75.2f, 68.6f)
        private val START_X = floatArrayOf(0f, 118f, 136f, 172f, 209f, 250f, 268f, 0f)
        private val START_Y = floatArrayOf(0f, 0f, 26f, -92f, 74f, -20f, 0f, 0f)
        private val WHEELS = floatArrayOf(50f, 78.6f)
        private val SKY_STOPS = floatArrayOf(0f, .42f, .8f, 1f)

        private fun colors(vararg c: Long) = IntArray(c.size) { c[it].toInt() }

        private val MORNING = Palette(
            colors(0xFF10245C, 0xFF5A5FA8, 0xFFF0A184, 0xFFFFD9A0), colors(0xFF8D7BA6, 0xFF4D4F86, 0xFF1F2A58),
            0xFFFFF0C9.toInt(), 0xFFFFC482.toInt(), GROUND + 30, 455f, 34f, .25f, .34f, 0xFF141B36.toInt(), 0xFF0B1027.toInt(),
        )
        private val DAY = Palette(
            colors(0xFF1F62CF, 0xFF4F97EA, 0xFF9CCBF5, 0xFFDFF0FB), colors(0xFF86B3D6, 0xFF4C86A8, 0xFF275A72),
            WHITE, 0xFFFFFAE1.toInt(), GROUND + 30, 372f, 26f, 0f, .1f, 0xFF26323F.toInt(), 0xFF173442.toInt(),
        )
        private val EVENING = Palette(
            colors(0xFF1B1747, 0xFF6B3479, 0xFFDF5A54, 0xFFFFA552), colors(0xFF7C3F72, 0xFF4A2A5E, 0xFF23183F),
            0xFFFFD08A.toInt(), 0xFFFF8C4B.toInt(), 420f, 506f, 38f, .35f, .42f, 0xFF19142E.toInt(), 0xFF0E0A1E.toInt(),
        )
        private val NIGHT = Palette(
            colors(0xFF040817, 0xFF0A1636, 0xFF152A5C, 0xFF27468A), colors(0xFF1C3368, 0xFF122450, 0xFF0A1636),
            INK, 0xFF96B4FF.toInt(), GROUND + 30, 372f, 21f, 1f, .5f, 0xFF080D1D.toInt(), 0xFF050812.toInt(),
        )

        private fun logoX(x: Float) = W / 2 - 1 + (x - 56) * LOGO_SCALE
        private fun logoY(y: Float) = 404 + (y - 54) * LOGO_SCALE

        private fun seg(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
        private fun out(x: Float) = 1 - (1 - x).pow(3)
        private fun inOut(x: Float) = if (x < .5f) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2
        private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k

        private fun alpha(color: Int, a: Float) = (color and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
        private fun blend(a: Int, b: Int, k: Float): Int {
            fun part(shift: Int) = mix((a shr shift and 255).toFloat(), (b shr shift and 255).toFloat(), k).toInt() shl shift
            return BLACK or part(16) or part(8) or part(0)
        }

        /** Fixed "random" number from 0 to 1, so trees and stars never jump between frames. */
        private fun random(n: Int): Float { val s = sin(n * 127.1) * 43758.5453; return (s - floor(s)).toFloat() }
    }
}
