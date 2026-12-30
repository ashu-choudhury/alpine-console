package dev.fingerpoint.probe

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.cactus.CactusCompletionParams
import com.cactus.CactusInitParams
import com.cactus.CactusLM
import com.cactus.ChatMessage
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream

/**
 * Mirage through Cactus.
 *
 * One Kotlin class so the coroutine API stays here and the Java side keeps its plain
 * blocking Engine interface. Images go to Cactus as a file path, which is what its
 * ChatMessage.images expects.
 *
 * The model stays loaded once prepared. That is deliberate and it is not a heat risk: a
 * loaded model costs memory, not CPU, and nothing here runs on a timer. All the thermal
 * discipline lives in ProbeService, which decides when a description is worth paying for.
 */
class CactusEngine(private val ctx: Context) : Engine {

    companion object {
        private const val TAG = "Fingerpoint"
        private const val PREFERRED_SLUG = "mirage"

        /** Tuned for a small crop: read text exactly first, describe second, no preamble. */
        private const val PROMPT =
            "You are reading a small region of a phone screen for a blind user. " +
            "If there is text, read it exactly. Otherwise say in under 10 words what is here. " +
            "Answer only, no preamble."
    }

    private val jpg = File(ctx.cacheDir, "fingerpoint-crop.jpg")

    enum class State { IDLE, PREPARING, READY, FAILED }

    @Volatile private var state: State = State.IDLE
    @Volatile private var slug: String? = null
    @Volatile private var lastError: String? = null
    private var lm: CactusLM? = null

    override fun name(): String = if (state == State.READY) "Mirage via Cactus" else "Cactus not ready"

    override fun ready(): Boolean = state == State.READY

    fun state(): State = state

    /** One sentence he can act on. Never a stack trace. */
    fun spokenState(): String = when (state) {
        State.READY -> "Mirage ready."
        State.PREPARING -> "The model is still preparing. Give it a moment."
        State.FAILED -> "Mirage is not available. " + (lastError ?: "Unknown reason.")
        State.IDLE -> "The model has not been prepared yet. Open Fingerpoint and press prepare."
    }

    private fun classify(t: Throwable): String = when {
        t is java.net.UnknownHostException -> "No network. Connect to the internet and try again."
        t is java.net.SocketTimeoutException -> "The download timed out. Try again on a better connection."
        t is java.io.IOException -> "The download failed. Check the connection and try again."
        else -> (t.message ?: t.javaClass.simpleName).take(120)
    }

    override fun stop() { unload() }

    /** Drop the model and its threads. Called when reading is paused or the service stops. */
    fun unload() {
        try { lm?.unload() } catch (t: Throwable) { Log.w(TAG, "unload", t) }
        lm = null
        state = State.IDLE
    }

    /** Blocking. Call from a background thread. */
    override fun start() { prepare() }

    fun lastError(): String? = lastError

    /** Blocking: discover, download if needed, load. Safe to call more than once. */
    fun prepare() {
        if (state == State.READY || state == State.PREPARING) return
        state = State.PREPARING
        lastError = null
        runBlocking {
            try {
                val model = CactusLM()
                val chosen = pickSlug(model)
                if (chosen == null) {
                    lastError = "The runtime offers no vision model."
                    state = State.FAILED
                    Log.w(TAG, lastError!!)
                    return@runBlocking
                }
                model.downloadModel(chosen)
                model.initializeModel(CactusInitParams(model = chosen))
                lm = model
                slug = chosen
                state = State.READY
                Log.i(TAG, "cactus ready: $chosen")
            } catch (t: Throwable) {
                lastError = classify(t)
                state = State.FAILED
                Log.w(TAG, "cactus prepare failed", t)
            }
        }
    }

    /** Prefer Mirage, otherwise any vision model the runtime offers. */
    private suspend fun pickSlug(model: CactusLM): String? {
        return try {
            val models = model.getModels()
            val vision = models.filter { it.supports_vision }
            val preferred = vision.firstOrNull { it.slug.contains(PREFERRED_SLUG, ignoreCase = true) }
            (preferred ?: vision.firstOrNull())?.slug
        } catch (t: Throwable) {
            Log.w(TAG, "getModels failed, trying preferred slug blind", t)
            PREFERRED_SLUG
        }
    }

    /** Blocking. Called on the service's background thread. */
    override fun describe(crop: Bitmap?): String? {
        val model = lm
        if (state != State.READY || crop == null || model == null) return null
        try {
            FileOutputStream(jpg).use { out ->
                crop.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "crop write failed", t)
            return null
        }
        val t0 = System.currentTimeMillis()
        return try {
            val result = runBlocking {
                model.generateCompletion(
                    messages = listOf(
                        ChatMessage(
                            content = PROMPT,
                            role = "user",
                            images = listOf(jpg.absolutePath)
                        )
                    ),
                    params = CactusCompletionParams(
                        model = slug ?: PREFERRED_SLUG,
                        temperature = 0.0,
                        maxTokens = 48
                    )
                )
            }
            Log.i(TAG, "cactus infer ${System.currentTimeMillis() - t0}ms success=${result?.success}")
            if (result != null && result.success) tidy(result.response) else null
        } catch (t: Throwable) {
            Log.w(TAG, "cactus inference failed", t)
            null
        }
    }

    private fun tidy(raw: String?): String? {
        if (raw == null) return null
        var s = raw.replace('\u0000', ' ').replace(Regex("\\s+"), " ").trim()
        if (s.length > 220) s = s.substring(0, 220)
        val lower = s.lowercase()
        if (lower.isEmpty() || lower == "none" || lower.contains("i cannot see")) return null
        if (lower.startsWith("answer:")) s = s.substring(7).trim()
        return s.ifEmpty { null }
    }
}
