package app.gamenative.service.indiegala

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A game whose file list cannot be trusted. Nothing of it is downloaded. */
class IndieGalaUnsafeException(message: String) : Exception(message)

/** A file of a build; [chunks] are the names of its 1 MB pieces, each ending in the piece's SHA-256. */
class IndieGalaFile(val path: String, val size: Long, val sha256: String, val chunks: List<String>)

/**
 * Reads a build's file lists, and refuses them when they show signs of tampering.
 *
 * This is not a formality. In December 2026 the live list of one of IndieGala's own freebies held
 * an entry meant to be written outside the game's folder, added a year after the game's release.
 */
object IndieGalaFiles {
    const val CHUNK = 1 shl 20

    private const val DAY_MS = 24 * 60 * 60_000L
    private const val DIRECTORY = "40"
    private val SHA = Regex("[0-9a-f]{64}")
    private val CHUNK_NAME = Regex("[A-Za-z0-9_-]{1,200}")

    /**
     * [name] as a relative path with forward slashes, or null when it could leave the game's folder
     * or is not a plain Windows file name.
     */
    fun safePath(name: String): String? {
        val parts = name.replace('\\', '/').split('/')
        val safe = parts.all { part ->
            part.isNotBlank() && part.trimEnd('.', ' ').isNotEmpty() && part.length <= 255 &&
                part.none { it.isISOControl() || it in ":*?\"<>|" }
        }
        return if (safe) parts.joinToString("/") else null
    }

    /** The day a version was released, from its date or from its name, which is usually a Unix time. */
    internal fun releasedAt(version: IndieGalaVersion): Long? {
        Regex("\\d{4}-\\d{2}-\\d{2}").find(version.date)?.let { day ->
            runCatching { LocalDate.parse(day.value) }.getOrNull()?.let { return it.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
        }
        runCatching { LocalDate.parse(version.date.trim(), DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) }.getOrNull()
            ?.let { return it.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
        return version.version.takeIf { it.matches(Regex("1\\d{9}")) }?.let { it.toLong() * 1000 }
    }

    /** Refuses a list that was changed on the server after the version it belongs to was released. */
    fun checkUnchanged(name: String, version: IndieGalaVersion, lastModified: Long?) {
        val released = releasedAt(version)
        if (released == null || lastModified == null) throw IndieGalaUnsafeException("$name: IndieGala doesn't say when its files were last changed, so they can't be trusted")
        if (lastModified > released + 3 * DAY_MS) {
            throw IndieGalaUnsafeException("$name was not downloaded: its file list on IndieGala was changed after release and may have been tampered with")
        }
    }

    private fun rows(name: String, data: ByteArray, columns: List<String>): List<List<String>> {
        val lines = String(data, Charsets.ISO_8859_1).split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
        val head = lines.firstOrNull()?.let(::cells).orEmpty()
        val at = columns.map { head.indexOf(it) }
        if (at.any { it < 0 }) throw IndieGalaUnsafeException("$name: its file list on IndieGala is not in the expected form")
        return lines.drop(1).map { line ->
            val cells = cells(line)
            at.map { cells.getOrNull(it) ?: throw IndieGalaUnsafeException("$name: its file list on IndieGala is damaged") }
        }
    }

    internal fun cells(line: String): List<String> {
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
                c == ',' && !quoted -> { out += cell.toString(); cell.clear() }
                else -> cell.append(c)
            }
            i++
        }
        return out + cell.toString()
    }

    /**
     * The files of a build from its two lists. One entry that is unsafe, or that the two lists do
     * not agree on, refuses the whole build: whoever changed it could have changed the rest too.
     */
    fun parse(name: String, manifest: ByteArray, chunkList: ByteArray): List<IndieGalaFile> {
        fun refuse(why: String): Nothing = throw IndieGalaUnsafeException("$name was not downloaded: $why, so it may have been tampered with")
        fun path(raw: String) = safePath(raw) ?: refuse("its file list on IndieGala has an unsafe file name")

        val chunks = LinkedHashMap<String, MutableList<String>>()
        for ((raw, chunk) in rows(name, chunkList, listOf("Filepath", "Chunk SHA"))) {
            if (!CHUNK_NAME.matches(chunk) || !SHA.matches(chunk.substringAfterLast('_'))) refuse("its file list on IndieGala has an invalid entry")
            chunks.getOrPut(path(raw)) { ArrayList() } += chunk
        }
        val seen = HashSet<String>()
        val files = ArrayList<IndieGalaFile>()
        for ((sizeText, sha, flags, raw) in rows(name, manifest, listOf("Size in Bytes", "SHA", "Flags", "File Name"))) {
            val path = path(raw)
            if (flags == DIRECTORY) continue
            val size = sizeText.toLongOrNull()?.takeIf { it >= 0 } ?: refuse("its file list on IndieGala has an invalid entry")
            if (!seen.add(path.lowercase(Locale.ROOT))) refuse("its file list on IndieGala names a file twice")
            val pieces = chunks.remove(path).orEmpty()
            if (size > 0 && (!SHA.matches(sha) || pieces.size.toLong() != (size + CHUNK - 1) / CHUNK)) refuse("its file lists on IndieGala don't match")
            files += IndieGalaFile(path, size, sha, if (size == 0L) emptyList() else pieces)
        }
        if (chunks.isNotEmpty()) refuse("its file lists on IndieGala don't match")
        if (files.none { it.size > 0 }) throw IndieGalaUnsafeException("$name has no files on IndieGala")
        return files
    }

    private val NOT_THE_GAME = listOf(
        "unins", "crashhandler", "crashreport", "crash_report", "prereq", "dxsetup", "dxwebsetup", "vcredist", "vc_redist",
        "dotnet", "directx", "physx", "redist", "setup", "installer", "oalinst", "notification_helper",
    )

    /** The game's own program among [files]: not a helper, nearest the top, then the best match for the [title]. */
    fun mainProgram(files: List<IndieGalaFile>, title: String): String? {
        fun plain(text: String) = text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val programs = files.filter { it.path.endsWith(".exe", ignoreCase = true) }
        val wanted = plain(title)
        return programs.filter { file -> NOT_THE_GAME.none { it in file.path.substringAfterLast('/').lowercase(Locale.ROOT) } }.ifEmpty { programs }
            .sortedWith(
                compareBy<IndieGalaFile> { it.path.count { c -> c == '/' } }
                    .thenByDescending { file ->
                        val have = plain(file.path.substringAfterLast('/').dropLast(4))
                        when {
                            have == wanted -> 2
                            have.length > 2 && (have in wanted || wanted in have) -> 1
                            else -> 0
                        }
                    }
                    .thenByDescending { it.size },
            ).firstOrNull()?.path
    }
}
