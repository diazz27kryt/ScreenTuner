package dev.screentuner

import android.content.Context
import java.util.Locale

data class Profile(
    val ratio: String = "4:3",       // "native" или "a:b" (длинная сторона : короткая)
    val scalePct: Int = 100,         // масштаб разрешения, %
    val density: Int = 0,            // 0 = не менять
    val saturation: Float = 1.0f,    // 0..2
    val contrast: Float = 1.0f,      // 0.5..1.5
    val brightness: Float = 0f,      // -0.2..0.2
    val warmth: Float = 0f           // -1..1 (холоднее .. теплее)
) {
    val colorNeutral: Boolean
        get() = saturation == 1f && contrast == 1f && brightness == 0f && warmth == 0f
}

data class ApplyResult(val log: String, val sizeChanged: Boolean)

object Tuner {

    private const val PREFS = "profile"

    fun load(ctx: Context): Profile {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Profile(
            ratio = p.getString("ratio", "4:3") ?: "4:3",
            scalePct = p.getInt("scale", 100),
            density = p.getInt("density", 0),
            saturation = p.getFloat("sat", 1f),
            contrast = p.getFloat("con", 1f),
            brightness = p.getFloat("bri", 0f),
            warmth = p.getFloat("warm", 0f)
        )
    }

    fun save(ctx: Context, pr: Profile) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("ratio", pr.ratio)
            .putInt("scale", pr.scalePct)
            .putInt("density", pr.density)
            .putFloat("sat", pr.saturation)
            .putFloat("con", pr.contrast)
            .putFloat("bri", pr.brightness)
            .putFloat("warm", pr.warmth)
            .apply()
    }

    fun isActive(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("active", false)

    private fun setActive(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("active", v).apply()
    }

    /** Родное разрешение экрана в портрете: (короткая, длинная). */
    fun physicalSize(): Pair<Int, Int>? {
        val out = Shell.run("wm size").out
        val m = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(out) ?: return null
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].toInt()
        return minOf(a, b) to maxOf(a, b)
    }

    private fun even(v: Double): Int {
        val r = Math.round(v).toInt()
        return if (r % 2 == 0) r else r + 1
    }

    /** Целевое разрешение (короткая, длинная) для профиля. */
    fun targetSize(phys: Pair<Int, Int>, p: Profile): Pair<Int, Int> {
        var shortSide = phys.first.toDouble()
        var longSide = phys.second.toDouble()
        if (p.ratio != "native") {
            val parts = p.ratio.split(":")
            val a = parts[0].toDouble()
            val b = parts[1].toDouble()
            val r = maxOf(a, b) / minOf(a, b)
            longSide = shortSide * r
            if (longSide > phys.second) {
                longSide = phys.second.toDouble()
                shortSide = longSide / r
            }
        }
        val k = p.scalePct / 100.0
        return even(shortSide * k) to even(longSide * k)
    }

    /** Команда цветовой матрицы SurfaceFlinger (транзакция 1015). */
    fun colorCommand(p: Profile): String {
        if (p.colorNeutral) return "service call SurfaceFlinger 1015 i32 0"

        val s = p.saturation
        val lr = 0.2126f
        val lg = 0.7152f
        val lb = 0.0722f
        val sat = arrayOf(
            floatArrayOf(lr * (1 - s) + s, lg * (1 - s), lb * (1 - s)),
            floatArrayOf(lr * (1 - s), lg * (1 - s) + s, lb * (1 - s)),
            floatArrayOf(lr * (1 - s), lg * (1 - s), lb * (1 - s) + s)
        )
        val c = p.contrast
        val gain = floatArrayOf(1f + 0.15f * p.warmth, 1f, 1f - 0.15f * p.warmth)
        val off = (1f - c) * 0.5f + p.brightness

        val sb = StringBuilder("service call SurfaceFlinger 1015 i32 1")
        fun f(v: Float) = sb.append(" f ").append(String.format(Locale.US, "%.4f", v))
        // матрица 4x4 по столбцам
        for (col in 0..2) {
            for (row in 0..2) f(c * gain[row] * sat[row][col])
            f(0f)
        }
        f(off); f(off); f(off); f(1f)
        return sb.toString()
    }

    fun apply(ctx: Context, p: Profile): ApplyResult {
        save(ctx, p)
        val log = StringBuilder()
        val phys = physicalSize()
        var changed = false
        if (phys == null) {
            log.append("Не удалось прочитать разрешение экрана\n")
        } else {
            val t = targetSize(phys, p)
            if (t != phys) {
                val r = Shell.run("wm size ${t.first}x${t.second}")
                log.append("wm size ${t.first}x${t.second}: ${r.out.ifEmpty { "ок" }}\n")
                changed = r.code == 0
            } else {
                Shell.run("wm size reset")
                log.append("Разрешение: родное\n")
            }
        }
        if (p.density > 0) {
            val r = Shell.run("wm density ${p.density}")
            log.append("wm density ${p.density}: ${r.out.ifEmpty { "ок" }}\n")
        }
        val c = Shell.run(colorCommand(p))
        log.append("Цвет: ${if (c.code == 0) "ок" else c.out}\n")
        setActive(ctx, true)
        return ApplyResult(log.toString().trim(), changed)
    }

    fun reset(ctx: Context): String {
        val a = Shell.run("wm size reset")
        val b = Shell.run("wm density reset")
        val c = Shell.run("service call SurfaceFlinger 1015 i32 0")
        setActive(ctx, false)
        return "Сброшено (${a.code}/${b.code}/${c.code})"
    }
}
