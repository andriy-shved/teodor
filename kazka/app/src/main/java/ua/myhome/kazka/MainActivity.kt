package ua.myhome.kazka

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.FutureTask

private const val MICROPHONE = 1

/** Shows assets/index.html; the page calls [Bridge] for storage, the voice and the screen. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var tts: TextToSpeech? = null
    private var pageReady = false
    private var sharedStory: String? = null

    /** Grows with every reading, so late events of a stopped one are ignored. */
    private var reading = 0

    private var player: MediaPlayer? = null
    private var recorder: MediaRecorder? = null
    private var recordingId = ""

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
            webChromeClient = WebChromeClient() // shows confirm()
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

    override fun onStop() {
        // The microphone is silenced in the background: wait for the reader to come back.
        recorder?.pause()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        recorder?.resume()
    }

    override fun onDestroy() {
        stopPlaying()
        finishRecording(keep = false)
        tts?.shutdown()
        web.destroy()
        super.onDestroy()
    }

    private fun voiceFile(id: String) = File(filesDir, "voice-" + id.filter { it.isLetterOrDigit() } + ".m4a")

    /** The new recording grows beside the old one, which stays until «Готово». */
    private fun draftFile() = File(filesDir, "voice-draft.m4a")

    private fun record(id: String) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recordingId = id
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE)
            return
        }
        stopPlaying()
        finishRecording(keep = false)
        recordingId = id
        @Suppress("DEPRECATION") // the constructor with a context needs Android 12
        val fresh = MediaRecorder()
        try {
            fresh.setAudioSource(MediaRecorder.AudioSource.MIC)
            fresh.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            fresh.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            fresh.setAudioSamplingRate(44100)
            fresh.setAudioEncodingBitRate(48000)
            fresh.setOutputFile(draftFile().path)
            fresh.prepare()
            fresh.start()
        } catch (e: Exception) {
            fresh.release()
            js("recStarted(false)")
            return
        }
        recorder = fresh
        js("recStarted(true)")
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        if (request != MICROPHONE) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) record(recordingId)
        else js("recStarted(false)")
    }

    /** Returns true if a recording was saved. */
    private fun finishRecording(keep: Boolean): Boolean {
        val active = recorder ?: return false
        recorder = null
        // stop() throws when nothing was captured yet.
        val captured = runCatching { active.stop() }.isSuccess
        active.release()
        if (keep && captured) return draftFile().renameTo(voiceFile(recordingId))
        draftFile().delete()
        return false
    }

    /** Plays a recording; [marks] are the milliseconds at which paragraphs 1, 2, … begin. */
    private fun play(id: String, marks: List<Int>) {
        stopPlaying()
        val run = ++reading
        tts?.stop()
        val fresh = MediaPlayer()
        try {
            fresh.setDataSource(voiceFile(id).path)
            fresh.prepare()
        } catch (e: Exception) {
            fresh.release()
            js("ttsEnd('error')")
            return
        }
        player = fresh
        fresh.setOnCompletionListener { if (run == reading) js("ttsEnd('')") }
        fresh.start()
        var line = -1
        root.post(object : Runnable {
            override fun run() {
                if (run != reading || player !== fresh) return
                val now = marks.count { it <= fresh.currentPosition }
                if (now != line) {
                    line = now
                    js("ttsLine($line)")
                }
                root.postDelayed(this, 200)
            }
        })
    }

    private fun stopPlaying() {
        player?.release()
        player = null
    }

    private fun speak(lines: List<String>) {
        stopPlaying()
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
            stopPlaying()
        }

        @JavascriptInterface
        fun hasVoice(id: String): Boolean = voiceFile(id).exists()

        @JavascriptInterface
        fun record(id: String) = runOnUiThread { this@MainActivity.record(id) }

        /** The page waits for the answer, to know whether to keep the paragraph marks. */
        @JavascriptInterface
        fun stopRecording(keep: Boolean): Boolean {
            val done = FutureTask { finishRecording(keep) }
            runOnUiThread(done)
            return done.get()
        }

        @JavascriptInterface
        fun play(id: String, marks: String) {
            val array = JSONArray(marks)
            val list = List(array.length()) { array.getInt(it) }
            runOnUiThread { this@MainActivity.play(id, list) }
        }

        @JavascriptInterface
        fun dropVoice(id: String) {
            voiceFile(id).delete()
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
