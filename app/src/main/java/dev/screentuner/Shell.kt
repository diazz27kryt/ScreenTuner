package dev.screentuner

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/** Выполнение команд с правами shell через Shizuku. */
object Shell {

    data class Result(val code: Int, val out: String)

    fun running(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Throwable) {
        false
    }

    fun granted(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    /** Shizuku.newProcess в API 13.x приватный, поэтому вызываем через рефлексию. */
    fun run(cmd: String): Result {
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
            val out = p.inputStream.bufferedReader().readText()
            Result(p.waitFor(), out.trim())
        } catch (e: Throwable) {
            Result(-1, e.toString())
        }
    }
}
