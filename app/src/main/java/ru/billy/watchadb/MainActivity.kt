package ru.billy.watchadb

import android.app.Activity
import android.content.Intent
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
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("p", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }
        etConn = field(root, "Подключение: ip:порт", prefs.getString("conn", "") ?: "")
        etPair = field(root, "Спаривание: ip:порт", prefs.getString("pair", "") ?: "")
        etCode = field(root, "Код спаривания (6 цифр)", "", number = true)
        button(root, "Подключить (уже спарены)") { doConnect() }
        button(root, "Спарить и подключить") { doBoth() }
        button(root, "Только спарить") { doPair() }
        button(root, "Установить APK на часы…") { pickApk() }
        etCmd = field(root, "Команда shell, напр. getprop ro.build.version.sdk", prefs.getString("cmd", "") ?: "")
        button(root, "Выполнить на часах") { doShell() }
        log = TextView(this).apply { setTextIsSelectable(true); textSize = 13f; setPadding(0, pad, 0, 0) }
        root.addView(log)
        scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun field(parent: LinearLayout, hint: String, value: String, number: Boolean = false): EditText {
        val e = EditText(this)
        e.hint = hint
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

    private fun hostPort(s: String): Pair<String, Int> {
        val t = s.trim()
        val i = t.lastIndexOf(':')
        require(i > 0) { "нужен формат ip:порт, а не «$t»" }
        return t.substring(0, i).trim() to t.substring(i + 1).trim().toInt()
    }

    private fun save() {
        prefs.edit()
            .putString("conn", etConn.text.toString())
            .putString("pair", etPair.text.toString())
            .putString("cmd", etCmd.text.toString())
            .apply()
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
            val ok = mgr.connect(ch, cp)
            say(if (ok) "✔ подключено" else "✖ connect вернул false")
        }
    }

    private fun readAll(dest: String): String {
        val mgr = AdbMgr.get(this)
        check(mgr.isConnected) { "нет подключения к часам" }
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
        bg("установка APK") {
            val mgr = AdbMgr.get(this)
            check(mgr.isConnected) { "нет подключения к часам" }
            val size = contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize }
            say("размер: $size байт, отправляю…")
            val st = mgr.openStream("exec:cmd package install -r -S $size")
            try {
                val out = st.openOutputStream()
                try { try { contentResolver.openInputStream(uri)!!.use { it.copyTo(out) } } catch (e: java.io.IOException) { say("обрыв при передаче: ${e.message}") } } catch (e: java.io.IOException) { say("обрыв при передаче: ${e.message}") }
                try { try { out.flush() } catch (e: Exception) { } } catch (e: Exception) { }
                say(try { st.openInputStream().readBytes().toString(Charsets.UTF_8).trim() } catch (e: Exception) { "ответа от часов нет: ${e.message}" })
            } finally {
                st.close()
            }
        }
    }
}
