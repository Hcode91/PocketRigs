package app.gamenative.service.store

import android.content.Context
import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import app.gamenative.data.DownloadInfo
import app.gamenative.data.GameSource
import app.gamenative.data.StoreGame
import app.gamenative.enums.SaveLocation
import app.gamenative.events.AndroidEvent
import app.gamenative.service.indiegala.IndieGalaApi
import app.gamenative.service.indiegala.IndieGalaArchive
import app.gamenative.service.indiegala.IndieGalaBundleItem
import app.gamenative.service.indiegala.IndieGalaBundles
import app.gamenative.service.indiegala.IndieGalaFile
import app.gamenative.service.indiegala.IndieGalaFiles
import app.gamenative.service.indiegala.IndieGalaHttpException
import app.gamenative.service.indiegala.IndieGalaInstaller
import app.gamenative.service.indiegala.IndieGalaLoginGate
import app.gamenative.service.indiegala.IndieGalaProduct
import app.gamenative.service.indiegala.IndieGalaUnsafeException
import app.gamenative.ui.enums.LibraryTab
import app.gamenative.ui.util.SnackbarManager
import com.winlator.container.Container
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/** IndieGala's freebies and showcase games: DRM-free, so they start like any other program. */
object IndieGalaStoreAdapter : StoreAdapter {
    private const val TAG = "IndieGala"

    /** What was installed, kept in the game's folder. */
    private const val RECORD = ".pocketrig-indiegala.json"

    /** Bundle downloads carry no version. */
    private const val BUNDLE_VERSION = "1"

    private val installer = IndieGalaInstaller()

    override val source = GameSource.INDIEGALA
    override val displayName = "IndieGala"

    override fun isSignedIn(context: Context): Boolean = IndieGalaApi.account(context) != null

    override fun accountName(context: Context): String? = IndieGalaApi.account(context)?.let { it.name.ifEmpty { displayName } }

    override suspend fun signIn(context: Context): Result<Unit> = IndieGalaLoginGate.signIn(context).onSuccess { showTab() }

    /** A saved choice of library tabs hides every tab added since; signing in is asking to see this one. */
    private fun showTab() {
        val tabs = PrefManager.libraryTabs
        if (LibraryTab.INDIEGALA in tabs) return
        PrefManager.libraryTabs = tabs + LibraryTab.INDIEGALA
        PluviaApp.events.emitJava(AndroidEvent.LibraryTabsChanged(PrefManager.libraryTabs))
    }

    override fun signOut(context: Context) = IndieGalaApi.signOut(context)

    override suspend fun fetchLibrary(context: Context): List<StoreGame> = IndieGalaApi.library(context, force = true).products.map { product ->
        StoreGame(
            source = source.name,
            productId = product.id,
            title = product.name,
            coverUrl = product.imageUrl,
            heroUrl = product.coverUrl.ifEmpty { product.imageUrl },
            developer = product.developer.takeUnless { it.equals("freebies", ignoreCase = true) }.orEmpty(),
            metadata = product.toJson().toString(),
        )
    } + withContext(Dispatchers.IO) { IndieGalaBundles.downloads(context) }.map { item ->
        StoreGame(source = source.name, productId = item.productId, title = item.name, coverUrl = item.imageUrl, heroUrl = item.imageUrl)
    }

    /** The bundle download behind [game], or null for a freebie or showcase game. */
    private suspend fun bundleItem(context: Context, game: StoreGame): IndieGalaBundleItem? {
        if (!game.productId.startsWith(IndieGalaBundles.PREFIX)) return null
        return withContext(Dispatchers.IO) { IndieGalaBundles.downloads(context) }.firstOrNull { it.productId == game.productId }
            ?: error("Open ${game.title}'s bundle again to download it")
    }

    /** Runs [use] on the item's address, and once more on a fresh one when IndieGala refuses it as out of date. */
    private suspend fun <T> withAddress(context: Context, item: IndieGalaBundleItem, use: suspend (String) -> T): T = try {
        use(item.downloadUrl)
    } catch (e: IndieGalaHttpException) {
        if (e.code !in listOf(401, 403, 404, 410)) throw e
        val fresh = IndieGalaBundles.contents(context, item.bundleId).firstOrNull { it.productId == item.productId }?.downloadUrl.orEmpty()
        if (fresh.isEmpty()) throw e
        use(fresh)
    }

    /** The game as IndieGala lists it now, or as it was last listed. */
    private suspend fun product(context: Context, game: StoreGame): IndieGalaProduct {
        val saved = runCatching { IndieGalaProduct.fromJson(JSONObject(game.metadata)) }.getOrNull()
        return try {
            IndieGalaApi.library(context, force = false).products.firstOrNull { it.id == game.productId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w("Library not read again: ${e.message}")
            null
        } ?: saved ?: error("${game.title} is not in your IndieGala library any more")
    }

    // ── Install ──────────────────────────────────────────────────────────────

    override suspend fun downloadSizes(context: Context, game: StoreGame): Pair<Long, Long>? = bundleItem(context, game)?.let { item ->
        withAddress(context, item) { url ->
            IndieGalaApi.open(context, url, method = "HEAD").use { response ->
                if (!response.isSuccessful) throw IndieGalaHttpException(response.code)
                // The archive and what comes out of it are on the phone together for a while.
                (response.header("Content-Length")?.toLongOrNull() ?: 0L).let { it to it * 2 }
            }
        }
    } ?: freebieSizes(context, game)

    private suspend fun freebieSizes(context: Context, game: StoreGame): Pair<Long, Long> = try {
        installer.plan(product(context, game)).totalBytes.let { it to it }
    } catch (e: IndieGalaUnsafeException) {
        // The install dialog has no room for a reason, and this one must not be missed.
        SnackbarManager.show(e.message.orEmpty())
        throw e
    }

    override suspend fun latestVersion(context: Context, game: StoreGame): String? =
        if (game.productId.startsWith(IndieGalaBundles.PREFIX)) null else product(context, game).liveVersion()?.version

    private suspend fun installBundleItem(context: Context, item: IndieGalaBundleItem, installDir: File, progress: DownloadInfo): String {
        Timber.tag(TAG).i("Installing ${item.name} from bundle ${item.bundleId}")
        progress.initializeBytesDownloaded(0)
        progress.updateStatusMessage(null)
        var pending = 0L
        withAddress(context, item) { url ->
            IndieGalaArchive.install(
                url, item.name, installDir,
                open = { address, from -> IndieGalaApi.open(context, address, from) },
                onTotal = { progress.setTotalExpectedBytes(it) },
                onBytes = { count, downloaded ->
                    pending += count
                    if (!downloaded || pending >= IndieGalaFiles.CHUNK) {
                        progress.updateBytesDownloaded(pending, trackSpeed = downloaded)
                        pending = 0
                        progress.emitProgressChange()
                    }
                },
                onUnpack = { progress.updateStatusMessage("Unpacking…") },
            )
        }
        withContext(Dispatchers.IO) {
            val files = installDir.walkTopDown().filter { it.isFile }.map { IndieGalaFile(it.relativeTo(installDir).path, it.length(), "", emptyList()) }.toList()
            File(installDir, RECORD).writeText(
                JSONObject().put("version", BUNDLE_VERSION).put("executable", IndieGalaFiles.mainProgram(files, item.name).orEmpty()).toString(),
            )
        }
        return BUNDLE_VERSION
    }

    override suspend fun install(context: Context, game: StoreGame, installDir: File, progress: DownloadInfo): String {
        bundleItem(context, game)?.let { return installBundleItem(context, it, installDir, progress) }
        val product = product(context, game)
        val plan = installer.plan(product)
        Timber.tag(TAG).i("Installing ${product.name} ${plan.version.version}: ${plan.files.size} files, ${plan.totalBytes} bytes")
        progress.setTotalExpectedBytes(plan.totalBytes)
        progress.initializeBytesDownloaded(0)
        progress.updateStatusMessage(null)
        val lock = Any()
        installer.install(plan, installDir) { count, downloaded ->
            synchronized(lock) { progress.updateBytesDownloaded(count, trackSpeed = downloaded) }
            progress.emitProgressChange()
        }
        val named = try {
            IndieGalaApi.start(product)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w("No start details for ${product.name}: ${e.message}")
            null
        }?.takeIf { File(installDir, it.executable).isFile }
        val executable = named?.executable ?: IndieGalaFiles.mainProgram(plan.files, product.name)
        withContext(Dispatchers.IO) {
            val files = plan.files.map { it.path }
            // Files of the version before that this one no longer has; anything else, saves included, stays.
            val old = record(installDir)?.optJSONArray("files") ?: JSONArray()
            val kept = files.mapTo(HashSet()) { it.lowercase() }
            for (i in 0 until old.length()) {
                IndieGalaFiles.safePath(old.optString(i))?.takeIf { it.lowercase() !in kept }?.let { File(installDir, it).delete() }
            }
            File(installDir, RECORD).writeText(
                JSONObject().put("version", plan.version.version).put("executable", executable.orEmpty())
                    .put("arguments", JSONArray(named?.arguments.orEmpty())).put("files", JSONArray(files)).toString(),
            )
        }
        Timber.tag(TAG).i("Installed ${product.name}: starts $executable ${named?.arguments.orEmpty()}")
        return plan.version.version
    }

    private fun record(installDir: File): JSONObject? =
        File(installDir, RECORD).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }

    // ── Launch ───────────────────────────────────────────────────────────────

    override fun executable(game: StoreGame, installDir: File): String? = record(installDir)?.optString("executable")?.ifEmpty { null }

    override suspend fun prepareLaunch(context: Context, container: Container, game: StoreGame, preferredSave: SaveLocation): StoreLaunchPrep =
        StoreLaunchPrep.Ready

    override fun launchCommand(context: Context, container: Container, game: StoreGame, gameDirWindows: String): StoreLaunch {
        val installDir = File(game.installPath)
        val record = record(installDir)
        val own = record?.optString("executable").orEmpty()
        val chosen = container.executablePath.ifEmpty { own }.replace('\\', '/').trimStart('/')
        // The developer's arguments are for the developer's program, not for one the user picked instead.
        val list = record?.optJSONArray("arguments")?.takeIf { chosen.equals(own, ignoreCase = true) } ?: JSONArray()
        val arguments = (0 until list.length()).joinToString(" ") { i -> list.optString(i).let { if (' ' in it) "\"$it\"" else it } }
        Timber.tag(TAG).i("Starting ${game.title}: $chosen $arguments")
        return StoreLaunch(
            command = "winhandler.exe \"${gameDirWindows.trimEnd('\\')}\\${chosen.replace('/', '\\')}\" $arguments".trimEnd(),
            workingDir = File(installDir, chosen).parentFile?.takeIf { it.isDirectory } ?: installDir,
        )
    }
}
