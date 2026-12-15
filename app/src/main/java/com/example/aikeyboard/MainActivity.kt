package com.example.aikeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var modelStatus: TextView
    private lateinit var vocab: EditText

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        fun label(s: String, size: Float = 15f) = col.addView(TextView(this).apply {
            text = s; textSize = size; setPadding(0, dp(14), 0, dp(4))
        })
        fun button(s: String, f: () -> Unit) = col.addView(Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { f() }
        })

        label("ШІ Клавіатура", 26f)

        label("1. Увімкніть клавіатуру і виберіть її")
        button("Налаштування клавіатур") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        button("Вибрати клавіатуру") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }

        label("2. Доступ до мікрофона")
        button("Надати доступ") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }

        label("3. Модель розпізнавання (після завантаження працює офлайн)")
        modelStatus = TextView(this)
        col.addView(modelStatus)
        button("Завантажити small (~180 МБ, рекомендовано)") { download(URL_SMALL) }
        button("Завантажити medium (~540 МБ, точніша, повільніша)") { download(URL_MEDIUM) }
        button("Імпортувати свій файл моделі (.bin)") {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                REQ_IMPORT
            )
        }

        label("4. Мова розпізнавання")
        val langs = listOf("uk" to "Українська", "auto" to "Автовизначення", "en" to "English")
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.second }
        )
        sp.setSelection(langs.indexOfFirst { it.first == Prefs.language(this) }.coerceAtLeast(0))
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                Prefs.prefs(this@MainActivity).edit().putString("lang", langs[pos].first).apply()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        col.addView(sp)

        label("5. Словник: імена, прізвища, терміни")
        col.addView(TextView(this).apply {
            text = "Один запис на рядок. «Олександр Шевченко» підкаже моделі написання. " +
                    "«шевченко=Шевченко» виправить результат після розпізнавання."
            textSize = 13f
        })
        vocab = EditText(this).apply {
            setText(Prefs.vocab(this@MainActivity))
            minLines = 6
            gravity = Gravity.TOP
        }
        col.addView(vocab)

        setContentView(ScrollView(this).apply { addView(col) })
        refreshModelStatus()
    }

    override fun onPause() {
        super.onPause()
        Prefs.prefs(this).edit().putString("vocab", vocab.text.toString()).apply()
    }

    private fun refreshModelStatus() {
        val f = Prefs.modelFile(this)
        modelStatus.text = if (f.exists()) "Модель встановлена (${f.length() shr 20} МБ)"
        else "Модель не встановлена"
    }

    private fun download(url: String) {
        modelStatus.text = "Завантаження…"
        Thread {
            try {
                val tmp = File(filesDir, "model.tmp")
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val b = ByteArray(65536)
                        var done = 0L
                        var last = 0L
                        while (true) {
                            val n = input.read(b)
                            if (n < 0) break
                            out.write(b, 0, n)
                            done += n
                            val now = SystemClock.uptimeMillis()
                            if (now - last > 500) {
                                last = now
                                val msg = if (total > 0) "Завантажено ${done shr 20} з ${total shr 20} МБ"
                                else "Завантажено ${done shr 20} МБ"
                                runOnUiThread { modelStatus.text = msg }
                            }
                        }
                    }
                }
                tmp.renameTo(Prefs.modelFile(this))
                runOnUiThread { refreshModelStatus() }
            } catch (e: Exception) {
                runOnUiThread { modelStatus.text = "Помилка завантаження: ${e.message}" }
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        modelStatus.text = "Копіюю файл…"
        Thread {
            try {
                val tmp = File(filesDir, "model.tmp")
                contentResolver.openInputStream(uri)!!.use { i ->
                    tmp.outputStream().use { o -> i.copyTo(o) }
                }
                tmp.renameTo(Prefs.modelFile(this))
                runOnUiThread { refreshModelStatus() }
            } catch (e: Exception) {
                runOnUiThread { modelStatus.text = "Помилка: ${e.message}" }
            }
        }.start()
    }

    companion object {
        private const val REQ_IMPORT = 10
        private const val URL_SMALL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin"
        private const val URL_MEDIUM =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium-q5_0.bin"
    }
}
