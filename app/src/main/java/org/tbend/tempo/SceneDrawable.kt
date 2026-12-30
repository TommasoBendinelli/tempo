package org.tbend.tempo

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A [Scene] drawn from shapes to fill a card: the picture on the right, the left kept calm for the title, and a
 *  shade from the left so white text reads on it. */
class SceneDrawable(private val scene: Scene) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var w = 0f
    private var h = 0f
    private var u = 1f // one unit: a hundredth of the height

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        w = b.width().toFloat(); h = b.height().toFloat(); u = h / 100f
        val random = Random(scene.ordinal * 7919L)
        when (scene) {
            Scene.BIRTHDAY -> birthday(canvas, random)
            Scene.CHRISTMAS -> christmas(canvas, random)
            Scene.PARTY -> party(canvas, random)
            Scene.HOLIDAY -> holiday(canvas)
            Scene.TRAVEL -> travel(canvas)
            Scene.FOOD -> food(canvas)
            Scene.MEETING -> meeting(canvas)
            Scene.SPORT -> sport(canvas)
            Scene.MOUNTAINS -> mountains(canvas, snow = true)
            Scene.DOCTOR -> doctor(canvas)
            Scene.MUSIC -> music(canvas)
            Scene.WINTER -> winter(canvas, random)
            Scene.SPRING -> spring(canvas, random)
            Scene.SUMMER -> summer(canvas)
            Scene.AUTUMN -> autumn(canvas, random)
        }
        // The shade under the title (bottom left).
        fill.shader = LinearGradient(0f, 0f, w * 0.75f, 0f, Color.argb(120, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
        canvas.restore()
    }

    // MARK: helpers

    private fun sky(canvas: Canvas, top: Int, bottom: Int) {
        fill.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
    }

    private fun color(c: Int, alpha: Int = 255): Paint = fill.apply { shader = null; color = c; this.alpha = alpha }

    private fun circle(canvas: Canvas, x: Float, y: Float, r: Float, c: Int, alpha: Int = 255) =
        canvas.drawCircle(x, y, r, color(c, alpha))

    private fun round(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, c: Int) =
        canvas.drawRoundRect(RectF(l, t, r, b), radius, radius, color(c))

    private fun stroke(c: Int, width: Float, alpha: Int = 255): Paint = line.apply { color = c; strokeWidth = width; this.alpha = alpha }

    private fun poly(canvas: Canvas, c: Int, vararg p: Float, alpha: Int = 255) {
        val path = Path()
        path.moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
        path.close()
        canvas.drawPath(path, color(c, alpha))
    }

    /** Small tilted papers all over. */
    private fun confetti(canvas: Canvas, random: Random, colors: List<Int>, count: Int, from: Float = 0.3f) {
        repeat(count) {
            val x = w * (from + random.nextFloat() * (1 - from))
            val y = h * random.nextFloat()
            canvas.save()
            canvas.rotate(random.nextFloat() * 180f, x, y)
            canvas.drawRoundRect(RectF(x - 2.2f * u, y - 0.9f * u, x + 2.2f * u, y + 0.9f * u), 0.6f * u, 0.6f * u,
                color(colors[random.nextInt(colors.size)], 220))
            canvas.restore()
        }
    }

    private fun sparkle(canvas: Canvas, x: Float, y: Float, r: Float, c: Int) =
        poly(canvas, c, x, y - r, x + r * 0.25f, y - r * 0.25f, x + r, y, x + r * 0.25f, y + r * 0.25f, x, y + r,
            x - r * 0.25f, y + r * 0.25f, x - r, y, x - r * 0.25f, y - r * 0.25f)

    private fun cloud(canvas: Canvas, x: Float, y: Float, s: Float, alpha: Int = 235) {
        circle(canvas, x, y, 6 * s * u, Color.WHITE, alpha)
        circle(canvas, x + 7 * s * u, y - 4 * s * u, 8 * s * u, Color.WHITE, alpha)
        circle(canvas, x + 15 * s * u, y, 6 * s * u, Color.WHITE, alpha)
        round(canvas, x, y - 2 * s * u, x + 15 * s * u, y + 6 * s * u, 3 * s * u, Color.WHITE)
    }

    private fun pine(canvas: Canvas, x: Float, base: Float, height: Float, c: Int) {
        val half = height * 0.32f
        for (k in 0 until 3) {
            val top = base - height + k * height * 0.22f
            val bottom = top + height * 0.5f
            val spread = half * (0.6f + k * 0.25f)
            poly(canvas, c, x, top, x + spread, bottom, x - spread, bottom)
        }
        round(canvas, x - height * 0.05f, base - height * 0.1f, x + height * 0.05f, base, 0f, 0xFF5D4037.toInt())
    }

    private fun hills(canvas: Canvas, back: Int, front: Int) {
        val p = Path()
        p.moveTo(0f, h * 0.75f)
        p.cubicTo(w * 0.25f, h * 0.55f, w * 0.5f, h * 0.85f, w * 0.75f, h * 0.62f)
        p.cubicTo(w * 0.85f, h * 0.55f, w * 0.95f, h * 0.6f, w, h * 0.58f)
        p.lineTo(w, h); p.lineTo(0f, h); p.close()
        canvas.drawPath(p, color(back))
        val q = Path()
        q.moveTo(0f, h * 0.9f)
        q.cubicTo(w * 0.3f, h * 0.78f, w * 0.6f, h * 0.98f, w, h * 0.8f)
        q.lineTo(w, h); q.lineTo(0f, h); q.close()
        canvas.drawPath(q, color(front))
    }

    // MARK: the scenes

    private fun birthday(canvas: Canvas, random: Random) {
        sky(canvas, 0xFFF7C6D9.toInt(), 0xFFC7B8F0.toInt())
        confetti(canvas, random, listOf(0xFFE57399.toInt(), 0xFF7E9CE8.toInt(), 0xFFF2C14E.toInt(), 0xFF64C3A6.toInt()), 34)
        // Cake.
        val cx = w * 0.66f
        round(canvas, cx - 16 * u, 66 * u, cx + 16 * u, 92 * u, 3 * u, 0xFFF06292.toInt())
        round(canvas, cx - 16 * u, 74 * u, cx + 16 * u, 78 * u, 0f, 0xFF3F3D7A.toInt())
        round(canvas, cx - 13 * u, 50 * u, cx + 13 * u, 67 * u, 3 * u, 0xFFFFF1E6.toInt())
        for (k in 0 until 5) circle(canvas, cx - 10 * u + k * 5 * u, 67 * u, 2.2f * u, 0xFFFFF1E6.toInt())
        for (k in 0 until 6) circle(canvas, cx - 11 * u + k * 4.4f * u, 56 * u, 0.9f * u, listOf(0xFFE57399.toInt(), 0xFF7E9CE8.toInt())[k % 2])
        round(canvas, cx - 1.2f * u, 36 * u, cx + 1.2f * u, 50 * u, 0.8f * u, 0xFFE57399.toInt())
        poly(canvas, 0xFFFFC107.toInt(), cx, 27 * u, cx + 2.6f * u, 33 * u, cx, 36.5f * u, cx - 2.6f * u, 33 * u)
        // Balloons with strings.
        val balloons = listOf(Triple(0.83f, 30f, 0xFF9C6ADE.toInt()), Triple(0.92f, 22f, 0xFFF48FB1.toInt()), Triple(0.76f, 16f, 0xFFF6C344.toInt()))
        for ((fx, cy, c) in balloons) {
            val x = w * fx
            canvas.drawLine(x, (cy + 13) * u, x + 3 * u, 100 * u, stroke(0xFF6D5A8A.toInt(), 0.5f * u))
            canvas.drawOval(RectF(x - 10 * u, (cy - 13) * u, x + 10 * u, (cy + 13) * u), color(c))
            poly(canvas, c, x, (cy + 12) * u, x + 2 * u, (cy + 15.5f) * u, x - 2 * u, (cy + 15.5f) * u)
            canvas.drawOval(RectF(x - 6 * u, (cy - 9) * u, x - 2.5f * u, (cy - 3) * u), color(Color.WHITE, 90))
        }
    }

    private fun christmas(canvas: Canvas, random: Random) {
        sky(canvas, 0xFF0E3B2C.toInt(), 0xFF1D5C40.toInt())
        repeat(40) { circle(canvas, w * random.nextFloat(), h * random.nextFloat(), (0.6f + random.nextFloat() * 1.6f) * u, Color.WHITE, 60 + random.nextInt(150)) }
        canvas.drawOval(RectF(w * 0.45f, 82 * u, w * 1.15f, 130 * u), color(0xFFF1F5F4.toInt()))
        // Tree with a star and balls.
        val x = w * 0.78f
        for (k in 0 until 3) {
            val top = 18f + k * 18f
            poly(canvas, listOf(0xFF2E7D32.toInt(), 0xFF388E3C.toInt(), 0xFF43A047.toInt())[k], x, top * u,
                x + (16 + k * 6) * u, (top + 28) * u, x - (16 + k * 6) * u, (top + 28) * u)
        }
        round(canvas, x - 3 * u, 74 * u, x + 3 * u, 86 * u, 0f, 0xFF6D4C41.toInt())
        sparkle(canvas, x, 16 * u, 6 * u, 0xFFFFD54F.toInt())
        val balls = listOf(-8f to 40f, 7f to 44f, -12f to 62f, 3f to 58f, 14f to 68f, -2f to 72f)
        balls.forEachIndexed { i, (dx, dy) -> circle(canvas, x + dx * u, dy * u, 2.2f * u, listOf(0xFFE53935.toInt(), 0xFFFFD54F.toInt(), 0xFF64B5F6.toInt())[i % 3]) }
        // Presents.
        round(canvas, x - 30 * u, 74 * u, x - 16 * u, 88 * u, 1.5f * u, 0xFFC62828.toInt())
        round(canvas, x - 24 * u, 74 * u, x - 22 * u, 88 * u, 0f, 0xFFFFD54F.toInt())
        round(canvas, x + 14 * u, 78 * u, x + 26 * u, 90 * u, 1.5f * u, 0xFF1565C0.toInt())
        round(canvas, x + 19 * u, 78 * u, x + 21 * u, 90 * u, 0f, 0xFFFFFFFF.toInt())
        for ((fx, fy) in listOf(0.5f to 20f, 0.6f to 60f, 0.93f to 30f)) sparkle(canvas, w * fx, fy * u, 3 * u, 0xFFFFE082.toInt())
    }

    private fun party(canvas: Canvas, random: Random) {
        sky(canvas, 0xFF1B1446.toInt(), 0xFF40307E.toInt())
        val bursts = listOf(Triple(0.68f, 35f, 0xFFFFD54F.toInt()), Triple(0.86f, 55f, 0xFFF06292.toInt()), Triple(0.55f, 70f, 0xFF4DD0E1.toInt()))
        for ((fx, fy, c) in bursts) {
            val x = w * fx; val y = fy * u
            for (k in 0 until 14) {
                val a = 2 * PI * k / 14
                val r1 = 5 * u; val r2 = 18 * u
                canvas.drawLine(x + (cos(a) * r1).toFloat(), y + (sin(a) * r1).toFloat(), x + (cos(a) * r2).toFloat(), y + (sin(a) * r2).toFloat(), stroke(c, 0.9f * u))
                circle(canvas, x + (cos(a) * (r2 + 2.5f * u)).toFloat(), y + (sin(a) * (r2 + 2.5f * u)).toFloat(), 1.1f * u, c)
            }
        }
        confetti(canvas, random, listOf(0xFFFFD54F.toInt(), 0xFFF06292.toInt(), 0xFF4DD0E1.toInt(), Color.WHITE), 22, from = 0.4f)
    }

    private fun holiday(canvas: Canvas) {
        sky(canvas, 0xFF7CC8F0.toInt(), 0xFFFFE3B3.toInt())
        circle(canvas, w * 0.7f, 30 * u, 13 * u, 0xFFFFC94D.toInt())
        circle(canvas, w * 0.7f, 30 * u, 18 * u, 0xFFFFC94D.toInt(), 70)
        cloud(canvas, w * 0.45f, 22 * u, 0.9f)
        round(canvas, 0f, 58 * u, w, 82 * u, 0f, 0xFF2BA3A6.toInt())
        for (k in 0 until 6) canvas.drawLine(w * (0.35f + k * 0.1f), (64 + (k % 3) * 5) * u, w * (0.39f + k * 0.1f), (64 + (k % 3) * 5) * u, stroke(Color.WHITE, 0.8f * u, 170))
        canvas.drawOval(RectF(w * 0.3f, 74 * u, w * 1.2f, 130 * u), color(0xFFF3D9A4.toInt()))
        // A palm tree.
        val x = w * 0.88f
        val trunk = Path().apply { moveTo(x, 92 * u); quadTo(x - 6 * u, 60 * u, x - 2 * u, 30 * u) }
        canvas.drawPath(trunk, stroke(0xFF8D6E63.toInt(), 3.2f * u))
        for (k in 0 until 6) {
            val a = PI * (1.05 + k * 0.17)
            val tip = Path().apply {
                moveTo(x - 2 * u, 30 * u)
                quadTo(x - 2 * u + (cos(a) * 14 * u).toFloat(), 30 * u + (sin(a) * 14 * u).toFloat() - 6 * u,
                    x - 2 * u + (cos(a) * 24 * u).toFloat(), 30 * u + (sin(a) * 18 * u).toFloat() + 6 * u)
            }
            canvas.drawPath(tip, stroke(listOf(0xFF2E7D32.toInt(), 0xFF43A047.toInt())[k % 2], 2.6f * u))
        }
        canvas.drawPath(Path().apply {
            moveTo(x - 2 * u, 30 * u); quadTo(x + 12 * u, 22 * u, x + 22 * u, 36 * u)
        }, stroke(0xFF43A047.toInt(), 2.6f * u))
    }

    private fun travel(canvas: Canvas) {
        sky(canvas, 0xFF4F86E8.toInt(), 0xFFAECBFF.toInt())
        cloud(canvas, w * 0.42f, 70 * u, 1.2f)
        cloud(canvas, w * 0.82f, 80 * u, 1.0f)
        cloud(canvas, w * 0.62f, 28 * u, 0.7f, alpha = 200)
        // The trail, then the plane.
        val trail = stroke(Color.WHITE, 0.9f * u, 170).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(3 * u, 2.5f * u), 0f) }
        canvas.drawPath(Path().apply { moveTo(w * 0.35f, 62 * u); quadTo(w * 0.55f, 60 * u, w * 0.72f, 42 * u) }, trail)
        line.pathEffect = null
        canvas.save()
        val px = w * 0.8f; val py = 36 * u
        canvas.rotate(-22f, px, py)
        round(canvas, px - 15 * u, py - 3 * u, px + 15 * u, py + 3 * u, 3 * u, Color.WHITE)
        poly(canvas, Color.WHITE, px - 2 * u, py, px + 5 * u, py, px - 5 * u, py + 16 * u, px - 9 * u, py + 16 * u)
        poly(canvas, Color.WHITE, px - 2 * u, py, px + 5 * u, py, px - 5 * u, py - 16 * u, px - 9 * u, py - 16 * u)
        poly(canvas, Color.WHITE, px - 13 * u, py, px - 9 * u, py, px - 14 * u, py - 8 * u, px - 16 * u, py - 8 * u)
        for (k in 0 until 4) circle(canvas, px + (2 + k * 3) * u, py - 0.6f * u, 0.8f * u, 0xFF4F86E8.toInt())
        canvas.restore()
    }

    private fun food(canvas: Canvas) {
        sky(canvas, 0xFFF4A259.toInt(), 0xFFE36A4E.toInt())
        for (k in 0 until 8) canvas.drawLine(w * (0.35f + k * 0.09f), 0f, w * (0.35f + k * 0.09f) - 30 * u, h, stroke(Color.WHITE, 2.2f * u, 28))
        val x = w * 0.74f; val y = 52 * u
        circle(canvas, x, y + 2 * u, 33 * u, Color.BLACK, 40)
        circle(canvas, x, y, 33 * u, 0xFFFDFDFD.toInt())
        circle(canvas, x, y, 25 * u, 0xFFEDEFF0.toInt())
        // A salad: leaves, tomatoes, an egg.
        for ((dx, dy) in listOf(-8f to -6f, 6f to -9f, 9f to 5f, -6f to 8f, 0f to 0f)) circle(canvas, x + dx * u, y + dy * u, 7 * u, 0xFF7CB342.toInt())
        for ((dx, dy) in listOf(-3f to -10f, 11f to -1f, -10f to 3f)) circle(canvas, x + dx * u, y + dy * u, 3.4f * u, 0xFFE53935.toInt())
        circle(canvas, x + 3 * u, y + 7 * u, 4.5f * u, Color.WHITE); circle(canvas, x + 3 * u, y + 7 * u, 2.2f * u, 0xFFFFC107.toInt())
        // Fork and knife.
        val f = x - 42 * u
        round(canvas, f - 1.2f * u, 36 * u, f + 1.2f * u, 88 * u, 1.2f * u, 0xFFECEFF1.toInt())
        for (k in -1..1) round(canvas, f + k * 2.6f * u - 0.6f * u, 18 * u, f + k * 2.6f * u + 0.6f * u, 34 * u, 0.6f * u, 0xFFECEFF1.toInt())
        round(canvas, f - 3.2f * u, 32 * u, f + 3.2f * u, 38 * u, 1.5f * u, 0xFFECEFF1.toInt())
        val k = x + 42 * u
        round(canvas, k - 1.4f * u, 18 * u, k + 2.6f * u, 56 * u, 2 * u, 0xFFECEFF1.toInt())
        round(canvas, k - 1.2f * u, 54 * u, k + 1.2f * u, 88 * u, 1.2f * u, 0xFFECEFF1.toInt())
    }

    private fun meeting(canvas: Canvas) {
        sky(canvas, 0xFF7E9E95.toInt(), 0xFFBFD3CB.toInt())
        // Notebook, a bit turned.
        canvas.save(); canvas.rotate(-12f, w * 0.6f, 50 * u)
        round(canvas, w * 0.52f, 22 * u, w * 0.52f + 36 * u, 82 * u, 2 * u, 0xFFFAFAF7.toInt())
        for (k in 0 until 7) canvas.drawLine(w * 0.52f + 5 * u, (32 + k * 7) * u, w * 0.52f + 31 * u, (32 + k * 7) * u, stroke(0xFF90A4AE.toInt(), 0.6f * u))
        round(canvas, w * 0.52f - 1 * u, 22 * u, w * 0.52f + 3 * u, 82 * u, 1 * u, 0xFF37474F.toInt())
        canvas.restore()
        // Pencil.
        canvas.save(); canvas.rotate(35f, w * 0.72f, 30 * u)
        round(canvas, w * 0.72f - 20 * u, 27 * u, w * 0.72f + 14 * u, 33 * u, 1 * u, 0xFFFFCA28.toInt())
        poly(canvas, 0xFFFFE0B2.toInt(), w * 0.72f + 14 * u, 27 * u, w * 0.72f + 21 * u, 30 * u, w * 0.72f + 14 * u, 33 * u)
        circle(canvas, w * 0.72f + 20 * u, 30 * u, 0.9f * u, 0xFF37474F.toInt())
        canvas.restore()
        // Clock.
        val cx = w * 0.86f; val cy = 56 * u
        circle(canvas, cx, cy, 20 * u, 0xFF3D3B8E.toInt())
        circle(canvas, cx, cy, 16.5f * u, Color.WHITE)
        for (k in 0 until 12) {
            val a = 2 * PI * k / 12
            circle(canvas, cx + (cos(a) * 13.5 * u).toFloat(), cy + (sin(a) * 13.5 * u).toFloat(), 0.7f * u, 0xFF3D3B8E.toInt())
        }
        canvas.drawLine(cx, cy, cx, cy - 10 * u, stroke(0xFF263238.toInt(), 1.4f * u))
        canvas.drawLine(cx, cy, cx + 7 * u, cy + 3 * u, stroke(0xFF263238.toInt(), 1.4f * u))
        circle(canvas, cx, cy, 1.4f * u, 0xFFE53935.toInt())
        // Coffee.
        val mx = w * 0.42f
        round(canvas, mx - 8 * u, 64 * u, mx + 8 * u, 84 * u, 3 * u, 0xFFFFFFFF.toInt())
        canvas.drawArc(RectF(mx + 5 * u, 68 * u, mx + 13 * u, 78 * u), -90f, 180f, false, stroke(Color.WHITE, 1.6f * u))
        for (k in -1..1) canvas.drawPath(Path().apply {
            moveTo(mx + k * 4 * u, 60 * u); quadTo(mx + k * 4 * u + 2 * u, 55 * u, mx + k * 4 * u, 50 * u)
        }, stroke(Color.WHITE, 0.8f * u, 150))
    }

    private fun sport(canvas: Canvas) {
        sky(canvas, 0xFF2F7DF6.toInt(), 0xFF22B8D6.toInt())
        // A running track in the corner.
        for (k in 0 until 4) {
            val r = (70 + k * 9) * u
            canvas.drawArc(RectF(w - r, h - r * 0.7f, w + r, h + r * 0.7f), 180f, 90f, false, stroke(0xFFD9653B.toInt(), 9 * u))
            canvas.drawArc(RectF(w - r - 4.5f * u, h - r * 0.7f - 4.5f * u, w + r + 4.5f * u, h + r * 0.7f + 4.5f * u), 180f, 90f, false, stroke(Color.WHITE, 0.6f * u, 200))
        }
        // A tennis ball and a dumbbell.
        val bx = w * 0.62f; val by = 34 * u
        circle(canvas, bx, by, 11 * u, 0xFFD4E157.toInt())
        canvas.drawArc(RectF(bx - 16 * u, by - 9 * u, bx - 2 * u, by + 9 * u), -60f, 120f, false, stroke(Color.WHITE, 1.2f * u))
        canvas.drawArc(RectF(bx + 2 * u, by - 9 * u, bx + 16 * u, by + 9 * u), 120f, 120f, false, stroke(Color.WHITE, 1.2f * u))
        val dx = w * 0.84f; val dy = 30 * u
        round(canvas, dx - 14 * u, dy - 1.5f * u, dx + 14 * u, dy + 1.5f * u, 1 * u, 0xFF455A64.toInt())
        for (s in listOf(-1, 1)) {
            round(canvas, dx + s * 10 * u - 2.5f * u, dy - 9 * u, dx + s * 10 * u + 2.5f * u, dy + 9 * u, 1.5f * u, 0xFF263238.toInt())
            round(canvas, dx + s * 15 * u - 2 * u, dy - 6 * u, dx + s * 15 * u + 2 * u, dy + 6 * u, 1.5f * u, 0xFF263238.toInt())
        }
    }

    private fun mountains(canvas: Canvas, snow: Boolean) {
        sky(canvas, 0xFF9FD3E6.toInt(), 0xFFE8F4FB.toInt())
        circle(canvas, w * 0.62f, 26 * u, 9 * u, 0xFFFFE082.toInt())
        val peaks = listOf(Triple(0.72f, 22f, 0xFF6F8FAF.toInt()), Triple(0.9f, 34f, 0xFF4E6D8C.toInt()), Triple(0.56f, 44f, 0xFF35506B.toInt()))
        for ((fx, top, c) in peaks) {
            val x = w * fx
            poly(canvas, c, x, top * u, x + 38 * u, 100 * u, x - 38 * u, 100 * u)
            if (snow) poly(canvas, Color.WHITE, x, top * u, x + 9 * u, (top + 13) * u, x + 3 * u, (top + 10) * u,
                x - 2 * u, (top + 14) * u, x - 9 * u, (top + 13) * u)
        }
        for (k in 0 until 7) pine(canvas, w * (0.4f + k * 0.09f), 100 * u, (14 + (k % 3) * 5) * u, 0xFF1E4D3A.toInt())
    }

    private fun doctor(canvas: Canvas) {
        sky(canvas, 0xFFCDEBF5.toInt(), 0xFF8EC5E8.toInt())
        val x = w * 0.76f; val y = 50 * u
        round(canvas, x - 22 * u, y - 22 * u, x + 22 * u, y + 22 * u, 8 * u, Color.WHITE)
        round(canvas, x - 4.5f * u, y - 14 * u, x + 4.5f * u, y + 14 * u, 1.5f * u, 0xFF26A69A.toInt())
        round(canvas, x - 14 * u, y - 4.5f * u, x + 14 * u, y + 4.5f * u, 1.5f * u, 0xFF26A69A.toInt())
        val ecg = Path().apply {
            moveTo(w * 0.3f, 80 * u); lineTo(w * 0.5f, 80 * u); lineTo(w * 0.5f + 4 * u, 70 * u); lineTo(w * 0.5f + 8 * u, 90 * u)
            lineTo(w * 0.5f + 12 * u, 76 * u); lineTo(w * 0.5f + 15 * u, 80 * u); lineTo(w, 80 * u)
        }
        canvas.drawPath(ecg, stroke(0xFFE53935.toInt(), 1.4f * u))
        // A heart.
        val hx = w * 0.56f; val hy = 34 * u
        circle(canvas, hx - 4 * u, hy, 5 * u, 0xFFEF5350.toInt()); circle(canvas, hx + 4 * u, hy, 5 * u, 0xFFEF5350.toInt())
        poly(canvas, 0xFFEF5350.toInt(), hx - 8.8f * u, hy + 1.5f * u, hx + 8.8f * u, hy + 1.5f * u, hx, hy + 11 * u)
    }

    private fun music(canvas: Canvas) {
        sky(canvas, 0xFF2A1A3E.toInt(), 0xFF5B2B6F.toInt())
        poly(canvas, 0xFFFFF59D.toInt(), w * 0.62f, 0f, w * 0.66f, 0f, w * 0.8f, h, w * 0.48f, h, alpha = 60)
        poly(canvas, 0xFFF8BBD0.toInt(), w * 0.88f, 0f, w * 0.92f, 0f, w * 1.02f, h, w * 0.72f, h, alpha = 50)
        round(canvas, w * 0.4f, 88 * u, w, h, 0f, 0xFF3B2150.toInt())
        fun note(x: Float, y: Float, c: Int, double: Boolean) {
            canvas.drawOval(RectF(x - 4.5f * u, y - 3.2f * u, x + 4.5f * u, y + 3.2f * u), color(c))
            canvas.drawLine(x + 4 * u, y, x + 4 * u, y - 20 * u, stroke(c, 1.3f * u))
            if (double) {
                canvas.drawOval(RectF(x + 11 * u, y - 5.2f * u, x + 20 * u, y + 1.2f * u), color(c))
                canvas.drawLine(x + 19.5f * u, y - 2 * u, x + 19.5f * u, y - 22 * u, stroke(c, 1.3f * u))
                canvas.drawLine(x + 4 * u, y - 20 * u, x + 19.5f * u, y - 22 * u, stroke(c, 2.6f * u))
            } else canvas.drawLine(x + 4 * u, y - 20 * u, x + 10 * u, y - 14 * u, stroke(c, 1.6f * u))
        }
        note(w * 0.6f, 58 * u, 0xFFFFD54F.toInt(), true)
        note(w * 0.82f, 44 * u, 0xFFF48FB1.toInt(), false)
        note(w * 0.9f, 76 * u, 0xFF80DEEA.toInt(), false)
        for ((fx, fy) in listOf(0.7f to 20f, 0.52f to 30f, 0.95f to 18f)) sparkle(canvas, w * fx, fy * u, 2.5f * u, Color.WHITE)
    }

    private fun winter(canvas: Canvas, random: Random) {
        sky(canvas, 0xFF7FA7D6.toInt(), 0xFFD6E6F5.toInt())
        hills(canvas, 0xFFE8F0F8.toInt(), Color.WHITE)
        for (k in 0 until 5) pine(canvas, w * (0.55f + k * 0.1f), (78 + (k % 2) * 6) * u, (22 + (k % 3) * 6) * u, 0xFF2F5D50.toInt())
        repeat(45) { circle(canvas, w * random.nextFloat(), h * random.nextFloat(), (0.6f + random.nextFloat() * 1.4f) * u, Color.WHITE, 120 + random.nextInt(130)) }
    }

    private fun spring(canvas: Canvas, random: Random) {
        sky(canvas, 0xFF9AD9F5.toInt(), 0xFFF3FBE8.toInt())
        cloud(canvas, w * 0.6f, 24 * u, 0.9f)
        hills(canvas, 0xFF9CCC65.toInt(), 0xFF7CB342.toInt())
        repeat(28) {
            val x = w * (0.3f + random.nextFloat() * 0.7f); val y = h * (0.8f + random.nextFloat() * 0.18f)
            val c = listOf(0xFFF48FB1.toInt(), 0xFFFFF176.toInt(), Color.WHITE, 0xFFCE93D8.toInt())[random.nextInt(4)]
            for (k in 0 until 5) {
                val a = 2 * PI * k / 5
                circle(canvas, x + (cos(a) * 1.4f * u).toFloat(), y + (sin(a) * 1.4f * u).toFloat(), 1.1f * u, c)
            }
            circle(canvas, x, y, 0.8f * u, 0xFFFFB300.toInt())
        }
    }

    private fun summer(canvas: Canvas) {
        sky(canvas, 0xFF4FC3F7.toInt(), 0xFFFFF3C4.toInt())
        circle(canvas, w * 0.8f, 30 * u, 14 * u, 0xFFFFCA28.toInt())
        circle(canvas, w * 0.8f, 30 * u, 20 * u, 0xFFFFCA28.toInt(), 60)
        round(canvas, 0f, 62 * u, w, 100 * u, 0f, 0xFF1E88E5.toInt())
        for (k in 0 until 8) canvas.drawLine(w * (0.3f + k * 0.09f), (70 + (k % 3) * 8) * u, w * (0.34f + k * 0.09f), (70 + (k % 3) * 8) * u, stroke(Color.WHITE, 0.9f * u, 180))
        // A sail.
        val x = w * 0.58f
        poly(canvas, Color.WHITE, x, 30 * u, x, 58 * u, x + 14 * u, 58 * u)
        poly(canvas, 0xFF6D4C41.toInt(), x - 10 * u, 60 * u, x + 18 * u, 60 * u, x + 14 * u, 65 * u, x - 6 * u, 65 * u)
    }

    private fun autumn(canvas: Canvas, random: Random) {
        sky(canvas, 0xFFF6C177.toInt(), 0xFFFBE3C4.toInt())
        hills(canvas, 0xFFD9822B.toInt(), 0xFFB85C1E.toInt())
        repeat(26) {
            val x = w * (0.3f + random.nextFloat() * 0.7f); val y = h * random.nextFloat() * 0.8f
            canvas.save(); canvas.rotate(random.nextFloat() * 360f, x, y)
            canvas.drawOval(RectF(x - 2.6f * u, y - 1.3f * u, x + 2.6f * u, y + 1.3f * u),
                color(listOf(0xFFD84315.toInt(), 0xFFF9A825.toInt(), 0xFF8D6E63.toInt(), 0xFFEF6C00.toInt())[random.nextInt(4)]))
            canvas.restore()
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
