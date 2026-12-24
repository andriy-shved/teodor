package ua.myhome.kazka

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Shows assets/index.html; the page calls [Bridge] for storage, the voice and the screen. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var tts: TextToSpeech? = null
    private var pageReady = false
    private var sharedStory: String? = null

    /** Grows with every reading, so late events of a stopped one are ignored. */
    private var reading = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.textZoom = 100
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    pageReady = true
                    deliverSharedStory()
                }
            }
            addJavascriptInterface(Bridge(), "Phone")
        }
        root = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.night))
            addView(web)
            // Android 15+ draws under the system bars and the keyboard.
            @Suppress("DEPRECATION")
            setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
                insets.consumeSystemWindowInsets()
            }
        }
        setContentView(root)
        // A recreated activity still holds the old share intent: do not add that story twice.
        if (savedInstanceState == null) takeSharedStory(intent)
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeSharedStory(intent)
        deliverSharedStory()
    }

    private fun takeSharedStory(intent: Intent) {
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent.action == Intent.ACTION_SEND && !fromHistory) {
            sharedStory = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        }
    }

    private fun deliverSharedStory() {
        val text = sharedStory ?: return
        if (!pageReady) return
        sharedStory = null
        js("shared(${JSONObject.quote(text)})")
    }

    private fun js(code: String) = web.evaluateJavascript(code, null)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("goBack()") { handled -> if (handled != "true") finish() }
    }

    override fun onDestroy() {
        tts?.shutdown()
        web.destroy()
        super.onDestroy()
    }

    private fun speak(lines: List<String>) {
        val id = ++reading
        val engine = tts
        if (engine != null) {
            read(engine, lines, id)
            return
        }
        var created: TextToSpeech? = null
        created = TextToSpeech(this) { status ->
            // The callback may come before the constructor returns: go on in the next message.
            root.post {
                val ready = created
                if (status != TextToSpeech.SUCCESS || ready == null) {
                    ready?.shutdown()
                    if (id == reading) js("ttsEnd('no-voice')")
                } else {
                    tts = ready
                    if (id == reading) read(ready, lines, id)
                }
            }
        }
    }

    private fun read(engine: TextToSpeech, lines: List<String>, id: Int) {
        if (engine.setLanguage(Locale.forLanguageTag("uk-UA")) < TextToSpeech.LANG_AVAILABLE) {
            js("ttsEnd('no-voice')")
            return
        }
        engine.setSpeechRate(0.9f)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun report(utterance: String, code: (Int) -> String?) = root.post {
                val (run, line) = utterance.split(":").map { it.toInt() }
                if (run == reading) code(line)?.let(::js)
            }

            override fun onStart(utterance: String) {
                report(utterance) { "ttsLine($it)" }
            }

            override fun onDone(utterance: String) {
                report(utterance) { if (it == lines.lastIndex) "ttsEnd('')" else null }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utterance: String) {
                report(utterance) { "ttsEnd('error')" }
            }
        })
        lines.forEachIndexed { i, line ->
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(line.take(TextToSpeech.getMaxSpeechInputLength() - 1), mode, null, "$id:$i")
            engine.playSilentUtterance(500, TextToSpeech.QUEUE_ADD, null)
        }
    }

    @Suppress("unused") // called from index.html
    private inner class Bridge {
        private val prefs = getSharedPreferences("kazka", Context.MODE_PRIVATE)

        @JavascriptInterface
        fun load(): String = prefs.getString("state", null) ?: "{}"

        @JavascriptInterface
        fun save(json: String) = prefs.edit().putString("state", json).apply()

        @JavascriptInterface
        fun speak(json: String) {
            val array = JSONArray(json)
            val lines = List(array.length()) { array.getString(it) }
            runOnUiThread { this@MainActivity.speak(lines) }
        }

        @JavascriptInterface
        fun hush() = runOnUiThread {
            reading++
            tts?.stop()
        }

        /** While a story is open the screen stays on; dimmed, it is also at minimum brightness. */
        @JavascriptInterface
        fun screen(reading: Boolean, dim: Boolean) = runOnUiThread {
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (reading) window.addFlags(flag) else window.clearFlags(flag)
            window.attributes = window.attributes.apply {
                screenBrightness =
                    if (dim) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            root.setBackgroundColor(if (dim) Color.rgb(10, 7, 5) else getColor(R.color.night))
        }
    }
}
