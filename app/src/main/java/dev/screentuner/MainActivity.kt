package dev.screentuner

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())

    private val ratioNames = listOf("Родное", "4:3", "5:4", "3:2", "16:10", "16:9")
    private val ratioValues = listOf("native", "4:3", "5:4", "3:2", "16:10", "16:9")
    private val scaleItems = listOf(100, 90, 80, 70, 60)

    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var grantBtn: Button
    private lateinit var ratioSp: Spinner
    private lateinit var scaleSp: Spinner
    private lateinit var densityEt: EditText
    private lateinit var satSb: SeekBar
    private lateinit var conSb: SeekBar
    private lateinit var briSb: SeekBar
    private lateinit var warmSb: SeekBar

    private var revertRunnable: Runnable? = null

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { refreshStatus() }
    }
    private val binderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshStatus() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(24))
        }
        scroll.addView(root)
        setContentView(scroll)

        label("Screen Tuner", 22f)
        status = label("", 14f)
        grantBtn = Button(this).apply {
            text = "Выдать доступ Shizuku"
            setOnClickListener {
                try {
                    Shizuku.requestPermission(1)
                } catch (e: Throwable) {
                    toast("Shizuku не запущен")
                }
            }
        }
        root.addView(grantBtn)

        val p = Tuner.load(this)

        label("Разрешение", 18f)
        ratioSp = spinner(ratioNames, ratioValues.indexOf(p.ratio).coerceAtLeast(0))
        label("Масштаб (меньше = больше FPS)", 14f)
        scaleSp = spinner(scaleItems.map { "$it%" }, scaleItems.indexOf(p.scalePct).coerceAtLeast(0))
        densityEt = EditText(this).apply {
            hint = "Плотность dpi (пусто = не менять)"
            inputType = InputType.TYPE_CLASS_NUMBER
            if (p.density > 0) setText(p.density.toString())
        }
        root.addView(densityEt)

        label("Цветокоррекция", 18f)
        satSb = slider("Насыщенность", 0, 200, (p.saturation * 100).toInt()) { "%.2f".format(it / 100f) }
        conSb = slider("Контраст", 50, 150, (p.contrast * 100).toInt()) { "%.2f".format(it / 100f) }
        briSb = slider("Яркость", -20, 20, (p.brightness * 100).toInt()) { "%.2f".format(it / 100f) }
        warmSb = slider("Тепло (минус = холоднее)", -100, 100, (p.warmth * 100).toInt()) { "%.2f".format(it / 100f) }

        val apply = Button(this).apply {
            text = "Применить"
            setOnClickListener { onApply() }
        }
        val reset = Button(this).apply {
            text = "Сбросить всё"
            setOnClickListener { onReset() }
        }
        root.addView(apply)
        root.addView(reset)

        label(
            "Профиль сохраняется. Плитку «Блэк Раша» можно добавить в шторку: она включает и выключает профиль одним нажатием.",
            12f
        )

        try {
            Shizuku.addRequestPermissionResultListener(permListener)
            Shizuku.addBinderReceivedListenerSticky(binderListener)
        } catch (_: Throwable) {
        }
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderReceivedListener(binderListener)
        } catch (_: Throwable) {
        }
    }

    private fun refreshStatus() {
        when {
            !Shell.running() -> {
                status.text = "Shizuku не запущен. Откройте Shizuku и запустите его через беспроводную отладку."
                grantBtn.visibility = View.GONE
            }
            !Shell.granted() -> {
                status.text = "Shizuku работает, нужен доступ для этого приложения."
                grantBtn.visibility = View.VISIBLE
            }
            else -> {
                status.text = "Shizuku готов."
                grantBtn.visibility = View.GONE
            }
        }
    }

    private fun collect(): Profile = Profile(
        ratio = ratioValues[ratioSp.selectedItemPosition],
        scalePct = scaleItems[scaleSp.selectedItemPosition],
        density = densityEt.text.toString().toIntOrNull() ?: 0,
        saturation = (satSb.progress + 0) / 100f,
        contrast = (conSb.progress + 50) / 100f,
        brightness = (briSb.progress - 20) / 100f,
        warmth = (warmSb.progress - 100) / 100f
    )

    private fun onApply() {
        if (!Shell.granted()) {
            refreshStatus()
            toast("Сначала выдайте доступ Shizuku")
            return
        }
        val p = collect()
        thread {
            val res = Tuner.apply(applicationContext, p)
            runOnUiThread {
                toast(res.log)
                if (res.sizeChanged) confirmDialog()
            }
        }
    }

    private fun onReset() {
        cancelRevert()
        thread {
            val msg = Tuner.reset(applicationContext)
            runOnUiThread { toast(msg) }
        }
    }

    /** Если не подтвердить за 15 секунд, настройки сбрасываются сами. */
    private fun confirmDialog() {
        cancelRevert()
        var left = 15
        val dlg = AlertDialog.Builder(this)
            .setTitle("Оставить настройки?")
            .setMessage("Сброс через $left с")
            .setPositiveButton("Оставить") { _, _ -> cancelRevert() }
            .setNegativeButton("Сбросить") { _, _ -> onReset() }
            .setCancelable(false)
            .create()
        dlg.show()
        val tick = object : Runnable {
            override fun run() {
                left--
                if (left <= 0) {
                    dlg.dismiss()
                    onReset()
                } else {
                    dlg.setMessage("Сброс через $left с")
                    ui.postDelayed(this, 1000)
                }
            }
        }
        revertRunnable = tick
        ui.postDelayed(tick, 1000)
    }

    private fun cancelRevert() {
        revertRunnable?.let { ui.removeCallbacks(it) }
        revertRunnable = null
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun label(text: String, size: Float): TextView {
        val tv = TextView(this).apply {
            this.text = text
            textSize = size
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(tv)
        return tv
    }

    private fun spinner(items: List<String>, selected: Int): Spinner {
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        sp.setSelection(selected)
        root.addView(sp)
        return sp
    }

    /** Ползунок со значением от min до max; progress хранится со сдвигом min. */
    private fun slider(name: String, min: Int, max: Int, cur: Int, fmt: (Int) -> String): SeekBar {
        val tv = label("", 14f)
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = (cur - min).coerceIn(0, max - min)
        tv.text = "$name: ${fmt(sb.progress + min)}"
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                tv.text = "$name: ${fmt(progress + min)}"
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(sb)
        return sb
    }
}
