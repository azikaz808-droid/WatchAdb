package ru.billy.watchadb

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var etConn: EditText
    private lateinit var etPair: EditText
    private lateinit var etCode: EditText
    private lateinit var etCmd: EditText
    private lateinit var tvStatus: TextView
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("p", MODE_PRIVATE) }
    @Volatile private var lastHost = ""

    private val ticker = object : Runnable {
        override fun run() {
            tvStatus.text = "Связь: " + KeepAliveService.status
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }
        tvStatus = TextView(this).apply { textSize = 15f; setPadding(0, 0, 0, pad / 2) }
        root.addView(tvStatus)
        etConn = field(root, "Подключение: ip:порт", prefs.getString("conn", "") ?: "")
        etPair = field(root, "Спаривание: ip:порт (порт без ip тоже можно)", prefs.getString("pair", "") ?: "")
        etCode = field(root, "Код спаривания (6 цифр)", "", number = true)
        button(root, "Подключить (уже спарены)") { doConnect() }
        button(root, "Спарить и подключить") { doBoth() }
        button(root, "Только спарить") { doPair() }
        button(root, "Установить APK на часы…") { pickApk() }
        etCmd = field(root, "Команда shell, напр. getprop ro.build.version.sdk", prefs.getString("cmd", "") ?: "")
        button(root, "Выполнить на часах") { doShell() }
        button(root, "Остановить фоновую службу") {
            stopService(Intent(this, KeepAliveService::class.java))
        }
        log = TextView(this).apply { setTextIsSelectable(true); textSize = 13f; setPadding(0, pad, 0, 0) }
        root.addView(log)
        scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        updateHost()
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        startForegroundService(Intent(this, KeepAliveService::class.java))
    }

    override fun onResume() {
        super.onResume()
        ui.post(ticker)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    private fun field(parent: LinearLayout, hint: String, value: String, number: Boolean = false): EditText {
        val lbl = TextView(this)
        lbl.text = hint
        lbl.textSize = 12f
        parent.addView(lbl)
        val e = EditText(this)
        e.setText(value)
        e.setSingleLine(true)
        if (number) e.inputType = InputType.TYPE_CLASS_NUMBER
        parent.addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return e
    }

    private fun button(parent: LinearLayout, text: String, onClick: () -> Unit) {
        val b = Button(this)
        b.text = text
        b.setOnClickListener { onClick() }
        parent.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun say(s: String) {
        ui.post {
            log.append(s + "\n")
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun bg(title: String, f: () -> Unit) {
        say("▶ $title")
        thread {
            try {
                f()
            } catch (e: Throwable) {
                say("✖ ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun updateHost() {
        lastHost = listOf(etConn, etPair).map { it.text.toString().trim() }
            .firstOrNull { it.contains(':') }?.substringBeforeLast(':') ?: ""
    }

    private fun hostPort(s: String): Pair<String, Int> {
        val d = s.trim()
        if (d.isNotEmpty() && d.all { it.isDigit() }) {
            require(lastHost.isNotEmpty()) { "в другом поле нет ip" }
            return lastHost to d.toInt()
        }
        val i = d.lastIndexOf(':')
        require(i > 0) { "нужен формат ip:порт, а не «$d»" }
        return d.substring(0, i).trim() to d.substring(i + 1).trim().toInt()
    }

    private fun save() {
        updateHost()
        prefs.edit()
            .putString("conn", etConn.text.toString())
            .putString("pair", etPair.text.toString())
            .putString("cmd", etCmd.text.toString())
            .apply()
    }

    private fun ensureConnected(mgr: AdbMgr) {
        if (mgr.isConnected) return
        val (h, p) = hostPort(prefs.getString("conn", "") ?: "")
        say("связи нет, подключаюсь к $h:$p…")
        check(mgr.connect(h, p)) { "не удалось подключиться" }
    }

    private fun doPair() {
        val a = etPair.text.toString()
        val code = etCode.text.toString().trim()
        save()
        bg("спаривание") {
            val (h, p) = hostPort(a)
            val ok = AdbMgr.get(this).pair(h, p, code)
            say(if (ok) "✔ спарено" else "✖ pair вернул false")
        }
    }

    private fun doConnect() {
        val a = etConn.text.toString()
        save()
        bg("подключение") {
            val (h, p) = hostPort(a)
            val ok = AdbMgr.get(this).connect(h, p)
            say(if (ok) "✔ подключено" else "✖ connect вернул false")
        }
    }

    private fun doBoth() {
        val pa = etPair.text.toString()
        val ca = etConn.text.toString()
        val code = etCode.text.toString().trim()
        save()
        bg("спаривание + подключение") {
            val (ph, pp) = hostPort(pa)
            val (ch, cp) = hostPort(ca)
            val mgr = AdbMgr.get(this)
            if (!mgr.pair(ph, pp, code)) {
                say("✖ спаривание не удалось")
                return@bg
            }
            say("✔ спарено")
            Thread.sleep(1500)
            val ok = mgr.connect(ch, cp)
            say(if (ok) "✔ подключено" else "✖ connect вернул false")
        }
    }

    private fun readAll(dest: String): String {
        val mgr = AdbMgr.get(this)
        ensureConnected(mgr)
        val st = mgr.openStream(dest)
        try {
            return st.openInputStream().readBytes().toString(Charsets.UTF_8)
        } finally {
            st.close()
        }
    }

    private fun doShell() {
        val cmd = etCmd.text.toString().trim()
        save()
        bg("shell: $cmd") {
            say(readAll("shell:$cmd").trim())
        }
    }

    private fun pickApk() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(i, 42)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 42 || resultCode != RESULT_OK) return
        save()
        bg("установка APK") {
            val mgr = AdbMgr.get(this)
            KeepAliveService.busy = true
            try {
                ensureConnected(mgr)
                val size = contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize }
                say("размер: $size байт, отправляю…")
                val st = mgr.openStream("exec:cmd package install -r -S $size")
                try {
                    val out = st.openOutputStream()
                    try {
                        contentResolver.openInputStream(uri)!!.use { it.copyTo(out) }
                    } catch (e: java.io.IOException) {
                        say("обрыв при передаче: ${e.message}")
                    }
                    try { out.flush() } catch (_: Exception) { }
                    say(
                        try {
                            st.openInputStream().readBytes().toString(Charsets.UTF_8).trim()
                        } catch (e: Exception) {
                            "ответа от часов нет: ${e.message}"
                        }
                    )
                } finally {
                    st.close()
                }
            } finally {
                KeepAliveService.busy = false
            }
        }
    }
}