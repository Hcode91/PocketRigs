package app.gamenative.service.store

import android.content.Context
import app.gamenative.data.DownloadInfo
import app.gamenative.data.GameSource
import app.gamenative.data.StoreGame
import app.gamenative.enums.SaveLocation
import app.gamenative.service.battlenet.BattleNetAuth
import app.gamenative.service.battlenet.BattleNetInstallListener
import app.gamenative.service.battlenet.BattleNetLaunch
import app.gamenative.service.battlenet.BattleNetLibrary
import app.gamenative.service.battlenet.BattleNetLoginGate
import app.gamenative.service.battlenet.BattleNetNative
import app.gamenative.service.battlenet.BattleNetTitles
import com.winlator.container.Container
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber

/**
 * Battle.net games without the Battle.net app: downloaded straight from Blizzard's servers and
 * signed in with a ticket from Blizzard's own login page. The approach is DroidDeck's (GPL-3.0).
 */
object BattleNetStoreAdapter : StoreAdapter {
    private const val TAG = "BattleNet"

    /** What was installed, kept in the game's folder for launches and updates. */
    private const val RECORD = ".pocketrig-battlenet.json"

    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    override val source = GameSource.BATTLENET
    override val displayName = "Battle.net"

    override fun isSignedIn(context: Context): Boolean = BattleNetAuth.account(context) != null

    override fun accountName(context: Context): String? = BattleNetAuth.account(context)?.let { it.battleTag.ifEmpty { displayName } }

    override suspend fun signIn(context: Context): Result<Unit> = BattleNetLoginGate.signIn(context)

    override fun signOut(context: Context) = BattleNetAuth.signOut(context)

    override suspend fun fetchLibrary(context: Context): List<StoreGame> {
        val profile = BattleNetLibrary.read(context)
        withContext(Dispatchers.IO) { BattleNetAuth.saveProfile(context, profile.battleTag, profile.email, profile.country) }
        return BattleNetTitles.owned(profile.games).map { title ->
            StoreGame(
                source = source.name,
                productId = title.uid,
                title = title.name,
                coverUrl = title.coverUrl,
                heroUrl = title.heroUrl,
            )
        }
    }

    // ── Install ──────────────────────────────────────────────────────────────

    private fun title(game: StoreGame) = BattleNetTitles.byUid(game.productId) ?: error("Unknown Battle.net game ${game.productId}")

    private fun record(installDir: File): JSONObject? =
        File(installDir, RECORD).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }

    private fun region(context: Context) = BattleNetAuth.account(context)?.region ?: BattleNetAuth.defaultRegion()

    private fun request(context: Context, title: BattleNetTitles.Title, dir: File, installed: JSONObject?): JSONObject {
        // An update stays on the region and language that are installed; only a new install follows the device.
        val locale = installed?.optString("locale").orEmpty()
        return JSONObject()
            .put("product", title.product)
            .put("uid", title.uid)
            .put("region", installed?.optString("region").orEmpty().ifEmpty { region(context) })
            .put("locale", locale.ifEmpty { BattleNetLaunch.localeTag() })
            .put("keepLocale", locale.isNotEmpty())
            .put("gameDir", dir.absolutePath)
            .put("maxWorkers", 16)
            .put("processWorkers", Runtime.getRuntime().availableProcessors().div(2).coerceIn(2, 4))
            .put("caBundle", "")
    }

    /**
     * The installer's own count, from a run stopped before the first game file: it needs the build's
     * file lists and download indexes, a few megabytes, and works in a scratch folder.
     */
    override suspend fun downloadSizes(context: Context, game: StoreGame): Pair<Long, Long>? {
        val title = title(game)
        val scratch = File(context.cacheDir, "battlenet-size-${title.uid}")
        try {
            return coroutineScope {
                val sizes = CompletableDeferred<Pair<Long, Long>>()
                val run = async {
                    BattleNetNative.install(
                        request(context, title, scratch, null),
                        object : BattleNetInstallListener {
                            override fun onSizes(pendingBytes: Long, totalBytes: Long) {
                                sizes.complete(pendingBytes to totalBytes)
                            }
                        },
                    )
                }
                val answer = select {
                    sizes.onAwait { it }
                    run.onAwait { null }
                }
                run.cancelAndJoin()
                answer
            }
        } finally {
            scratch.deleteRecursively()
        }
    }

    override suspend fun install(context: Context, game: StoreGame, installDir: File, progress: DownloadInfo): String {
        val title = title(game)
        val previous = record(installDir)
        val request = request(context, title, installDir, previous)
        Timber.tag(TAG).i("Installing ${title.name}: product=${title.product} region=${request["region"]} locale=${request["locale"]} update=${previous != null}")
        val listener = object : BattleNetInstallListener {
            private var shown = -1L

            override fun onLog(line: String) = Timber.tag(TAG).d(line)

            override fun onStatus(text: String) {
                progress.updateStatusMessage(text)
                progress.emitProgressChange()
            }

            override fun onProgress(done: Long, total: Long, files: Int, filesTotal: Int) = synchronized(this) {
                if (shown < 0) {
                    progress.setTotalExpectedBytes(total)
                    progress.initializeBytesDownloaded(done)
                    progress.updateStatusMessage(null)
                    shown = done
                } else if (done > shown) {
                    progress.updateBytesDownloaded(done - shown)
                    shown = done
                }
                progress.emitProgressChange()
            }
        }
        val result = BattleNetNative.install(request, listener)
        val layout = result.optJSONObject("layout") ?: JSONObject()
        val build = result.optString("buildConfig")
        withContext(Dispatchers.IO) {
            File(installDir, RECORD).writeText(
                JSONObject()
                    .put("uid", title.uid)
                    .put("region", request["region"])
                    .put("locale", result.optString("locale").ifEmpty { request.getString("locale") })
                    .put("version", result.optString("version"))
                    .put("buildConfig", build)
                    .put("layout", layout)
                    .toString(2),
            )
        }
        val start = BattleNetLaunch.start(title, layout)
        check(start != null && File(installDir, start.executable).isFile) { "${title.name} was downloaded without a program to start" }
        Timber.tag(TAG).i("Installed ${title.name} ${result.optString("version")}: ${start.executable} ${start.arguments}")
        return build
    }

    override suspend fun latestVersion(context: Context, game: StoreGame): String? = withContext(Dispatchers.IO) {
        val region = record(File(game.installPath))?.optString("region").orEmpty().ifEmpty { region(context) }
        val host = if (region == "cn") "cn.version.battlenet.com.cn" else "$region.version.battle.net"
        val request = Request.Builder().url("https://$host/v2/products/${title(game).product}/versions").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else latestBuild(response.body?.string().orEmpty(), region)
        }
    }

    /** The build [region] is on, from the version server's table. */
    internal fun latestBuild(table: String, region: String): String? {
        val rows = table.lines().filter { it.isNotBlank() && !it.startsWith("##") }.map { it.split('|') }
        val head = rows.firstOrNull()?.map { it.substringBefore('!') } ?: return null
        val regionAt = head.indexOf("Region")
        val buildAt = head.indexOf("BuildConfig")
        if (regionAt < 0 || buildAt < 0) return null
        return rows.drop(1).firstOrNull { it.getOrNull(regionAt) == region }?.getOrNull(buildAt)?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
    }

    // ── Launch ───────────────────────────────────────────────────────────────

    private fun start(game: StoreGame, installDir: File): BattleNetLaunch.Start? =
        record(installDir)?.optJSONObject("layout")?.let { BattleNetLaunch.start(title(game), it) }

    override fun executable(game: StoreGame, installDir: File): String? = start(game, installDir)?.executable

    override suspend fun prepareLaunch(context: Context, container: Container, game: StoreGame, preferredSave: SaveLocation): StoreLaunchPrep {
        if (!isSignedIn(context)) signIn(context).onFailure { return StoreLaunchPrep.Failed(it.message.orEmpty()) }
        BattleNetLoginGate.ensureTicket(context, title(game).code).onFailure { return StoreLaunchPrep.Failed(it.message.orEmpty()) }
        return StoreLaunchPrep.Ready
    }

    override fun launchCommand(context: Context, container: Container, game: StoreGame, gameDirWindows: String): StoreLaunch {
        val title = title(game)
        val installDir = File(game.installPath)
        val wine = File(container.rootDir, ".wine")
        val userReg = File(wine, "user.reg")
        val account = BattleNetAuth.account(context)
        val ticket = account?.tickets?.get(title.code)
        // Written only now: a container's first boot replaces the registry hives written before it.
        if (account != null && ticket != null) {
            val user = BattleNetLaunch.windowsUser(File(wine, "drive_c"))
            val locale = record(installDir)?.optString("locale").orEmpty().ifEmpty { BattleNetLaunch.localeTag() }
            BattleNetLaunch.writeOptions(userReg, title, account, ticket, locale, user)
            Timber.tag(TAG).i("Launch options for ${title.code} written for $user, $locale")
        } else {
            BattleNetLaunch.clearOptions(userReg, title)
            Timber.tag(TAG).w("${title.name} starts without a sign-in ticket")
        }
        val start = start(game, installDir)
        val executable = container.executablePath.ifEmpty { start?.executable.orEmpty() }.replace('/', '\\').trimStart('\\')
        val arguments = start?.arguments.orEmpty().joinToString(" ")
        Timber.tag(TAG).i("Starting ${title.name}: $executable $arguments")
        return StoreLaunch(
            command = "winhandler.exe \"${gameDirWindows.trimEnd('\\')}\\$executable\" $arguments".trimEnd(),
            workingDir = start?.folder?.takeIf { it.isNotEmpty() }?.let { File(installDir, it) } ?: installDir,
        )
    }
}
