package app.gamenative.service.indiegala

import app.gamenative.itch.ItchInstaller
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.Response

/** Installs a bundle's DRM-free game, which comes as one archive or program instead of checked pieces. */
object IndieGalaArchive {
    private const val PART = ".pocketrig-download"
    private const val UNPACKED = ".pocketrig-unpacked"

    enum class Kind { ZIP, SEVEN_ZIP, TAR_GZ, PROGRAM }

    /** What a file is by its first bytes; its name on the server may not say. */
    internal fun kind(head: ByteArray): Kind {
        fun starts(vararg bytes: Int) = head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
        return when {
            starts('P'.code, 'K'.code, 3, 4) -> Kind.ZIP
            starts('7'.code, 'z'.code, 0xBC, 0xAF) -> Kind.SEVEN_ZIP
            starts(0x1F, 0x8B) -> Kind.TAR_GZ
            starts('M'.code, 'Z'.code) -> Kind.PROGRAM
            starts('R'.code, 'a'.code, 'r'.code, '!'.code) -> throw IOException("It comes as a RAR file, which PocketRig can't unpack yet")
            else -> throw IOException("IndieGala didn't send a game file")
        }
    }

    /** Downloads [url] into [dir] and unpacks it there. A stopped download continues where it was. */
    suspend fun install(
        url: String,
        name: String,
        dir: File,
        open: suspend (url: String, from: Long) -> Response,
        onTotal: (Long) -> Unit,
        onBytes: (count: Long, downloaded: Boolean) -> Unit,
        onUnpack: () -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val part = File(dir, PART)
        download(url, part, open, onTotal, onBytes)
        onUnpack()
        val head = ByteArray(8).let { buffer -> part.inputStream().use { input -> buffer.copyOf(input.read(buffer).coerceAtLeast(0)) } }
        val kind = try {
            kind(head)
        } catch (e: IOException) {
            part.delete()
            throw e
        }
        val unpacked = File(dir, UNPACKED)
        unpacked.deleteRecursively()
        unpacked.mkdirs()
        val job = currentCoroutineContext().job
        val tick = { job.ensureActive() }
        try {
            when (kind) {
                Kind.ZIP -> ItchInstaller.unzip(part, unpacked, tick)
                Kind.SEVEN_ZIP -> ItchInstaller.un7z(part, unpacked, tick)
                Kind.TAR_GZ -> ItchInstaller.untarGz(part, unpacked, tick)
                Kind.PROGRAM -> part.copyTo(File(unpacked, name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "game" } + ".exe"))
            }
            ItchInstaller.flattenSingleFolder(unpacked)
            if (!ItchInstaller.containsExe(unpacked)) throw IOException("There is no Windows program in this download")
            for (child in unpacked.listFiles().orEmpty()) {
                val target = File(dir, child.name)
                if (target.exists()) target.deleteRecursively()
                if (!child.renameTo(target)) throw IOException("${child.name} could not be put in place")
            }
            part.delete()
        } catch (e: IOException) {
            // A whole download that can't be unpacked won't get better by keeping it.
            part.delete()
            throw e
        } finally {
            unpacked.deleteRecursively()
        }
    }

    private suspend fun download(url: String, part: File, open: suspend (String, Long) -> Response, onTotal: (Long) -> Unit, onBytes: (Long, Boolean) -> Unit) {
        val held = part.length()
        open(url, held).use { response ->
            // Asked to go on from the end of a finished file, a server answers that there is nothing there.
            val range = response.header("Content-Range").orEmpty()
            if (response.code == 416 && range.substringAfterLast('/').toLongOrNull() == held && held > 0) {
                onTotal(held)
                onBytes(held, false)
                return
            }
            if (!response.isSuccessful) throw IndieGalaHttpException(response.code)
            val body = response.body ?: throw IOException("IndieGala sent nothing")
            val continues = response.code == 206 && range.startsWith("bytes $held-")
            if (response.code == 206 && !continues) throw IOException("IndieGala sent the wrong part of the file")
            val start = if (continues) held else 0L
            val total = body.contentLength().takeIf { it >= 0 }?.plus(start)
            if (total != null) {
                val free = part.absoluteFile.parentFile?.usableSpace ?: Long.MAX_VALUE
                if (free < total - start) throw IOException("There is not enough free space")
                onTotal(total)
            }
            if (start > 0) onBytes(start, false)
            val context = currentCoroutineContext()
            FileOutputStream(part, continues).use { out ->
                val buffer = ByteArray(1 shl 16)
                val input = body.byteStream()
                while (true) {
                    context.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    onBytes(n.toLong(), true)
                }
            }
            if (total != null && part.length() != total) throw IOException("The download ended early. Start it again to continue")
        }
    }
}

class IndieGalaHttpException(val code: Int) : IOException("IndieGala answered $code")
