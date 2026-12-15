package com.example.aikeyboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.sqrt

class AiKeyboardService : InputMethodService() {

    private enum class Mode { UK, EN, SYM, EMOJI }
    private enum class Voice { IDLE, RECORDING, BUSY }

    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val recorder = Recorder()
    private val engine = WhisperEngine()

    private lateinit var root: LinearLayout
    private var statusView: TextView? = null
    private var mode = Mode.UK
    private var letterMode = Mode.UK
    private var shift = false
    private var caps = false
    private var lastShiftTap = 0L
    private var voice = Voice.IDLE
    private var statusText = ""
    private var emojiCat = 0

    private val dark: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    private val bgColor get() = if (dark) 0xFF1B1B1F.toInt() else 0xFFE6E8EC.toInt()
    private val keyColor get() = if (dark) 0xFF3A3B42.toInt() else Color.WHITE
    private val specialColor get() = if (dark) 0xFF2A2B31.toInt() else 0xFFC9CDD4.toInt()
    private val textColor get() = if (dark) Color.WHITE else Color.BLACK
    private val accent = 0xFF3F7DF0.toInt()
    private val red = 0xFFD32F2F.toInt()
    private val gray = 0xFF8A8D94.toInt()

    // ---------- життєвий цикл ----------

    override fun onCreateInputView(): View {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recorder.onLimit = { ui.post { if (voice == Voice.RECORDING) finishRecording() } }
        render()
        return root
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (voice == Voice.RECORDING) {
            recorder.stop()
            voice = Voice.IDLE
            statusText = ""
            render()
        }
    }

    override fun onDestroy() {
        recorder.stop()
        worker.execute { engine.release() }
        worker.shutdown()
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(8).toFloat()
    }

    private fun setStatus(s: String) {
        statusText = s
        statusView?.text = s
    }

    private fun render() {
        root.removeAllViews()
        root.setBackgroundColor(bgColor)
        root.setPadding(dp(3), dp(2), dp(3), dp(4))
        statusView = TextView(this).apply {
            text = statusText
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            layoutParams = LinearLayout.LayoutParams(-1, dp(20))
        }
        root.addView(statusView)
        when (mode) {
            Mode.UK -> letters(UK_ROWS, true)
            Mode.EN -> letters(EN_ROWS, true)
            Mode.SYM -> letters(SYM_ROWS, false)
            Mode.EMOJI -> emoji()
        }
        root.addView(bottomRow())
    }

    private fun key(
        label: String,
        weight: Float = 1f,
        special: Boolean = false,
        repeat: Boolean = false,
        bg: Int? = null,
        onTap: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 20f
        setTextColor(if (bg != null && bg != keyColor && bg != specialColor) Color.WHITE else textColor)
        background = rounded(bg ?: if (special) specialColor else keyColor)
        layoutParams = LinearLayout.LayoutParams(0, dp(48), weight).apply {
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
        if (repeat) {
            setOnTouchListener(repeatTouch(onTap))
        } else {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
            }
        }
    }

    private fun repeatTouch(onTap: () -> Unit) = View.OnTouchListener { v, e ->
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
                val r = object : Runnable {
                    override fun run() { onTap(); ui.postDelayed(this, 50) }
                }
                v.tag = r
                ui.postDelayed(r, 400)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                (v.tag as? Runnable)?.let { ui.removeCallbacks(it) }
        }
        true
    }

    private fun row(views: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it) }
    }

    private fun letters(rows: List<String>, withShift: Boolean) {
        rows.forEachIndexed { i, r ->
            val views = mutableListOf<View>()
            if (i == 2 && withShift) {
                views += key(
                    if (caps) "⇪" else "⇧", 1.4f, true,
                    bg = if (shift || caps) accent else null
                ) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastShiftTap < 400) { caps = true; shift = true }
                    else if (caps) { caps = false; shift = false }
                    else shift = !shift
                    lastShiftTap = now
                    render()
                }
            }
            r.forEach { ch ->
                val c = ch.toString()
                val shown = if (withShift && (shift || caps)) c.uppercase() else c
                views += key(shown) {
                    commit(shown)
                    if (shift && !caps) { shift = false; render() }
                }
            }
            if (i == 2) views += key("⌫", 1.4f, true, true) { backspace() }
            root.addView(row(views))
        }
    }

    private fun emoji() {
        val icons = EMOJI.keys.toList()
        val tabs = mutableListOf<View>()
        icons.forEachIndexed { i, icon ->
            tabs += key(icon, bg = if (i == emojiCat) accent else null) { emojiCat = i; render() }
        }
        tabs += key("⌫", 1.4f, true, true) { backspace() }
        root.addView(row(tabs))

        val cols = 8
        val cell = (resources.displayMetrics.widthPixels - dp(6)) / cols
        val grid = GridLayout(this).apply { columnCount = cols }
        EMOJI[icons[emojiCat]]!!.forEach { e ->
            grid.addView(TextView(this).apply {
                text = e
                textSize = 24f
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply { width = cell; height = dp(46) }
                setOnClickListener { commit(e) }
            })
        }
        val sv = ScrollView(this).apply { addView(grid) }
        root.addView(sv, LinearLayout.LayoutParams(-1, dp(188)))
    }

    private fun bottomRow(): LinearLayout {
        val inLetters = mode == Mode.UK || mode == Mode.EN
        val v = mutableListOf<View>()
        v += key(if (inLetters) "123" else "ABC", 1.2f, true) {
            mode = if (inLetters) Mode.SYM else letterMode
            render()
        }
        v += key("😀", 1f, true) {
            mode = if (mode == Mode.EMOJI) letterMode else Mode.EMOJI
            render()
        }
        v += key("🌐", 1f, true) {
            letterMode = if (letterMode == Mode.UK) Mode.EN else Mode.UK
            mode = letterMode
            render()
        }
        v += key(
            when (voice) { Voice.RECORDING -> "⏹"; Voice.BUSY -> "…"; else -> "🎤" },
            1.4f,
            bg = when (voice) { Voice.RECORDING -> red; Voice.BUSY -> gray; else -> accent }
        ) { onMic() }
        v += key(",", 0.8f) { commit(",") }
        v += key(if (letterMode == Mode.UK) "Українська" else "English", 3f) { commit(" ") }
            .also { it.textSize = 14f }
        v += key(".", 0.8f) { commit(".") }
        v += key("↵", 1.2f, true) { enter() }
        return row(v)
    }

    // ---------- введення ----------

    private fun commit(s: String) { currentInputConnection?.commitText(s, 1) }

    private fun backspace() {
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) ic.commitText("", 1)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    private fun enter() {
        val ei = currentInputEditorInfo
        val action = (ei?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnterAction = ei != null && (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (noEnterAction || action == EditorInfo.IME_ACTION_NONE ||
            action == EditorInfo.IME_ACTION_UNSPECIFIED
        ) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        else currentInputConnection?.performEditorAction(action)
    }

    // ---------- голосовий ввід ----------

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun onMic() {
        when (voice) {
            Voice.BUSY -> {}
            Voice.RECORDING -> finishRecording()
            Voice.IDLE -> startRecording()
        }
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Надайте доступ до мікрофона в застосунку «ШІ Клавіатура»")
            openApp(); return
        }
        if (!Prefs.modelFile(this).exists()) {
            toast("Спершу завантажте модель розпізнавання")
            openApp(); return
        }
        if (!recorder.start()) { setStatus("Не вдалося запустити мікрофон"); return }
        voice = Voice.RECORDING
        statusText = "Говоріть… натисніть ⏹, коли закінчите"
        render()
    }

    private fun finishRecording() {
        val audio = recorder.stop()
        voice = Voice.BUSY
        statusText = "Розпізнаю…"
        render()

        val model = Prefs.modelFile(this)
        val lang = Prefs.language(this)
        val vocab = Vocabulary(Prefs.vocab(this))

        worker.execute {
            val result = runCatching {
                // замало звуку або тиша — не запускаємо модель (вона вигадує тексти на тиші)
                if (audio.size < 6400 || rms(audio) < 0.004f) ""
                else {
                    engine.ensureLoaded(model)
                    vocab.apply(engine.transcribe(audio, lang, vocab.prompt(lang)))
                }
            }
            ui.post {
                voice = Voice.IDLE
                result.onSuccess { t ->
                    if (t.isNotBlank()) { commit("$t "); statusText = "" }
                    else statusText = "Нічого не розпізнано"
                }.onFailure { statusText = "Помилка: ${it.message}" }
                render()
            }
        }
    }

    private fun rms(a: FloatArray): Float {
        var s = 0.0
        for (x in a) s += x * x
        return sqrt(s / a.size).toFloat()
    }

    companion object {
        private val UK_ROWS = listOf("йцукенгшщзхї", "фівапролджє", "ячсмитьбюґ")
        private val EN_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        private val SYM_ROWS = listOf("1234567890", "@#₴%&-+()/", "!\"':;?*=_")
    }
}
