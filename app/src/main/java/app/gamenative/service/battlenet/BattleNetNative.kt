package app.gamenative.service.battlenet

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What the native installer reports back. The names are looked up from Rust, so they are kept by ProGuard. */
interface BattleNetInstallListener {
    fun onLog(line: String) {}
    fun onStatus(text: String) {}
    fun onCheck(doneBytes: Long, totalBytes: Long, files: Int, filesTotal: Int) {}
    fun onSizes(pendingBytes: Long, totalBytes: Long) {}
    fun onProgress(done: Long, total: Long, files: Int, filesTotal: Int) {}

    /** Asked before an installed file is replaced; false stops the install. */
    fun beforeReplace(): Boolean = true
    fun onComplete(success: Boolean, cancelled: Boolean, error: String, result: String) {}
}

/** Blizzard's content delivery client (`app/src/main/cpp/pocketbnet`, a Rust library ported from DroidDeck). */
object BattleNetNative {
    private class Outcome(val success: Boolean, val cancelled: Boolean, val error: String, val result: String)

    private val loaded: Boolean by lazy { runCatching { System.loadLibrary("pocketbnet") }.isSuccess }

    /**
     * Runs an install and returns its result. Cancelling the coroutine stops the download and
     * returns only once the native side has stopped writing files.
     */
    suspend fun install(request: JSONObject, events: BattleNetInstallListener): JSONObject = withContext(Dispatchers.IO) {
        check(loaded) { "The Battle.net downloader is missing from this build" }
        val done = CompletableDeferred<Outcome>()
        val bridge = object : BattleNetInstallListener by events {
            override fun onComplete(success: Boolean, cancelled: Boolean, error: String, result: String) {
                done.complete(Outcome(success, cancelled, error, result))
            }
        }
        val handle = nativeInstall(request.toString(), bridge)
        if (handle == 0L && !done.isCompleted) error("The Battle.net download could not start")
        try {
            val outcome = try {
                done.await()
            } catch (e: CancellationException) {
                if (handle != 0L) nativeCancel(handle)
                withContext(NonCancellable) { done.await() }
                throw e
            }
            if (outcome.cancelled) throw CancellationException("Battle.net download cancelled")
            if (!outcome.success) error(outcome.error.ifEmpty { "The Battle.net download failed" })
            runCatching { JSONObject(outcome.result) }.getOrElse { JSONObject() }
        } finally {
            if (handle != 0L) nativeRelease(handle)
        }
    }

    @JvmStatic private external fun nativeCall(op: String, request: String): String?
    @JvmStatic private external fun nativeInstall(request: String, listener: BattleNetInstallListener): Long
    @JvmStatic private external fun nativeCancel(handle: Long)
    @JvmStatic private external fun nativeRelease(handle: Long)
}
