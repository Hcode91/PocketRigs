package app.gamenative.service.indiegala

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Installs a build in 1 MB pieces, following FreeCarnival (GPL-3.0). Each piece and then each whole
 * file is checked before a file gets its real name, so a stopped download continues where it was
 * and an update never leaves a half-written file in the game.
 */
class IndieGalaInstaller(
    private val retryMs: Long = 700,
    private val fetch: suspend (url: String, limit: Int) -> IndieGalaFetched = { url, limit -> IndieGalaApi.get(url, limit) },
) {
    class Plan(val version: IndieGalaVersion, val files: List<IndieGalaFile>, val base: String) {
        val totalBytes: Long get() = files.sumOf { it.size }
    }

    suspend fun plan(product: IndieGalaProduct): Plan {
        val version = product.liveVersion() ?: throw IOException("IndieGala has no Windows download for ${product.name}")
        val base = "$CONTENT/dev_fold_${product.namespace}/${product.id}/${version.os}/"
        suspend fun list(name: String): ByteArray {
            val answer = retrying { fetch(base + name, LIST_LIMIT).also { if (it.code >= 500) throw IOException("IndieGala answered ${it.code}") } }
            if (answer.code != 200) throw IOException("IndieGala has no files for ${product.name} (${answer.code})")
            IndieGalaFiles.checkUnchanged(product.name, version, answer.lastModified)
            return answer.body
        }
        return Plan(version, IndieGalaFiles.parse(product.name, list("${version.version}_manifest.csv"), list("${version.version}_manifest_chunks.csv")), base)
    }

    /** Installs [plan] into [dir]. [onBytes] gets every byte that is in place, whether found there or downloaded. */
    suspend fun install(plan: Plan, dir: File, onBytes: (count: Long, downloaded: Boolean) -> Unit) = withContext(Dispatchers.IO) {
        val root = dir.canonicalFile
        val gate = Semaphore(WORKERS)
        for (file in plan.files) {
            currentCoroutineContext().ensureActive()
            val target = File(root, file.path)
            // The names were checked when the list was read; this also covers a link already in the folder.
            if (!target.canonicalPath.startsWith(root.path + File.separator)) throw IndieGalaUnsafeException("${file.path} would be written outside the game's folder")
            target.parentFile?.mkdirs()
            when {
                file.size == 0L -> if (!target.isFile || target.length() != 0L) target.writeBytes(ByteArray(0))
                target.isFile && target.length() == file.size && sha256(target) == file.sha256 -> onBytes(file.size, false)
                else -> download(plan, file, target, gate, onBytes)
            }
        }
    }

    private suspend fun download(plan: Plan, file: IndieGalaFile, target: File, gate: Semaphore, onBytes: (Long, Boolean) -> Unit) {
        val part = File(target.path + PART)
        RandomAccessFile(part, "rw").use { out ->
            val held = out.length()
            if (held != file.size) out.setLength(file.size)
            val channel = out.channel
            fun length(index: Int) = minOf(IndieGalaFiles.CHUNK.toLong(), file.size - index.toLong() * IndieGalaFiles.CHUNK).toInt()
            coroutineScope {
                file.chunks.indices.chunked(BATCH).forEach { batch ->
                    batch.map { index ->
                        async {
                            gate.withPermit {
                                val size = length(index)
                                val at = index.toLong() * IndieGalaFiles.CHUNK
                                val name = file.chunks[index]
                                val sha = name.substringAfterLast('_')
                                if (at + size <= held) {
                                    val found = java.nio.ByteBuffer.allocate(size)
                                    while (found.hasRemaining() && channel.read(found, at + found.position()) > 0) Unit
                                    if (!found.hasRemaining() && sha256(found.array()) == sha) {
                                        onBytes(size.toLong(), false)
                                        return@withPermit
                                    }
                                }
                                val body = retrying {
                                    val answer = fetch(plan.base + name, IndieGalaFiles.CHUNK)
                                    if (answer.code != 200) throw IOException("IndieGala answered ${answer.code} for ${file.path}")
                                    if (answer.body.size != size || sha256(answer.body) != sha) throw IOException("${file.path} did not arrive intact")
                                    answer.body
                                }
                                val data = java.nio.ByteBuffer.wrap(body)
                                while (data.hasRemaining()) channel.write(data, at + data.position())
                                onBytes(size.toLong(), true)
                            }
                        }
                    }.awaitAll()
                }
            }
        }
        if (sha256(part) != file.sha256) {
            part.delete()
            throw IOException("${file.path} did not pass its final check. Start the download again")
        }
        if (target.exists() && !target.delete() || !part.renameTo(target)) throw IOException("${file.path} could not be put in place")
    }

    private suspend fun <T> retrying(work: suspend () -> T): T {
        repeat(TRIES - 1) { attempt ->
            try {
                return work()
            } catch (_: IOException) {
                delay(retryMs shl attempt)
            }
        }
        return work()
    }

    companion object {
        const val WORKERS = 8
        const val PART = ".pocketrig-part"
        private const val BATCH = 64
        private const val TRIES = 5
        private const val LIST_LIMIT = 64 shl 20
        private const val CONTENT = "https://content.indiegalacdn.com/DevShowCaseSourceVolume"

        private fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(it) }

        internal fun sha256(data: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").apply { update(data) })

        private suspend fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 18)
            file.inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return hex(digest)
        }
    }
}
