package app.gamenative.service.indiegala

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IndieGalaTest {
    @get:Rule val folder = TemporaryFolder()

    private val released = IndieGalaVersion("1760532702", "win", true, "2025-10-15T12:51:57.640")
    private val day = 24 * 60 * 60_000L

    private fun resource(name: String) = javaClass.classLoader!!.getResourceAsStream("indiegala/$name")!!.readBytes()

    private fun product(vararg versions: IndieGalaVersion) =
        IndieGalaProduct("25bb9ba0-56e4", "freebies", "battle-ram", "Battle Ram", versions = versions.toList())

    // ── Library ──────────────────────────────────────────────────────────────

    @Test
    fun libraryIsReadFromTheAccountAnswer() {
        val library = IndieGalaApi.parseLibrary(
            """{"status":"success","user_found":"true","_indiegala_username":"Tester","showcase_content":{"content":{"user_collection":[
               {"prod_id_key_name":"25bb9ba0-56e4","prod_dev_namespace":"freebies","prod_slugged_name":"battle-ram","prod_name":"BATTLE RAM",
                "prod_dev_image":"1760533443.png","prod_dev_cover":null,"version":[{"status":2,"enabled":1,"version":"1760532702","os":"win","date":"2025-10-15T12:51:57.640"}]},
               {"prod_id_key_name":"../../x","prod_dev_namespace":"freebies","prod_slugged_name":"bad","prod_name":"Bad id"}]}}}""",
        )!!
        assertEquals("Tester", library.name)
        assertEquals(listOf("BATTLE RAM"), library.products.map { it.name })
        val game = library.products.single()
        assertEquals("https://www.indiegalacdn.com/imgs/devs/freebies/products/25bb9ba0-56e4/prodmain/1760533443.png", game.imageUrl)
        assertEquals("", game.coverUrl)
        assertEquals("1760532702", game.liveVersion()?.version)
        assertEquals(game, IndieGalaProduct.fromJson(JSONObject(game.toJson().toString())))
        assertNull(IndieGalaApi.parseLibrary("""{"status":"failure","message":"exception"}"""))
        assertNull(IndieGalaApi.parseLibrary("""{"status":"success","user_found":"false"}"""))
        assertEquals(0, IndieGalaApi.parseLibrary("""{"status":"success","user_found":"true"}""")!!.products.size)
    }

    @Test
    fun onlyTheEnabledWindowsUploadIsUsed() {
        val game = product(
            IndieGalaVersion("1999999999", "win", false, "2026-12-25T21:13:11"),
            IndieGalaVersion("None", "win", true, "2026-12-22T03:39:12"),
            IndieGalaVersion("..", "win", true, "2026-12-07T19:46:22"),
            IndieGalaVersion("1770000000", "mac", true, "2026-02-01T00:00:00"),
            released,
        )
        assertEquals(released, game.liveVersion())
        assertNull(product(released.copy(enabled = false)).liveVersion())
    }

    @Test
    fun startDetailsDropTheClientsOwnFolder() {
        val start = IndieGalaApi.parseStart("""{"product_data":{"exe_path":"syberia-ii\\bin\\Syberia2.exe","args":"-a$-b c"}}""", "syberia-ii")!!
        assertEquals("bin/Syberia2.exe", start.executable)
        assertEquals(listOf("-a", "-b c"), start.arguments)
        assertNull(IndieGalaApi.parseStart("""{"product_data":{"exe_path":null}}""", "x"))
        assertNull(IndieGalaApi.parseStart("""{"product_data":{"exe_path":"..\\..\\evil.exe"}}""", "x"))
        assertNull(IndieGalaApi.parseStart("<html>", "x"))
    }

    // ── File lists ───────────────────────────────────────────────────────────

    @Test
    fun pathsCannotLeaveTheGamesFolder() {
        assertEquals("data/My File (1).pak", IndieGalaFiles.safePath("data\\My File (1).pak"))
        for (bad in listOf("..\\a", "a\\..\\..\\b", "/etc/passwd", "\\\\server\\x", "C:\\Windows\\a.dll", "a/./b", "a//b", "", " ", "...", "a\u0000b", "x\"y")) {
            assertNull(bad, IndieGalaFiles.safePath(bad))
        }
    }

    @Test
    fun aRealListIsRead() {
        val files = IndieGalaFiles.parse("Battle Ram", resource("clean_manifest.csv"), resource("clean_manifest_chunks.csv"))
        assertEquals(6, files.size)
        assertEquals(6, files.first { it.path == "Battle_Ram.exe" }.chunks.size)
        assertEquals("Battle_Ram.exe", IndieGalaFiles.mainProgram(files, "BATTLE RAM"))
    }

    /** The list one of IndieGala's freebies was really being served with in December 2026. */
    @Test
    fun aRealTamperedListIsRefused() {
        assertThrows(IndieGalaUnsafeException::class.java) {
            IndieGalaFiles.parse("My Darkest Witch", resource("tampered_manifest.csv"), resource("tampered_manifest_chunks.csv"))
        }
        // Each of the two lists is enough on its own.
        assertThrows(IndieGalaUnsafeException::class.java) {
            IndieGalaFiles.parse("My Darkest Witch", resource("clean_manifest.csv"), resource("tampered_manifest_chunks.csv"))
        }
    }

    @Test
    fun aListChangedAfterReleaseIsRefused() {
        val at = IndieGalaFiles.releasedAt(released)!!
        IndieGalaFiles.checkUnchanged("x", released, at + day)
        IndieGalaFiles.checkUnchanged("x", released, at - 30 * day)
        assertThrows(IndieGalaUnsafeException::class.java) { IndieGalaFiles.checkUnchanged("x", released, at + 30 * day) }
        assertThrows(IndieGalaUnsafeException::class.java) { IndieGalaFiles.checkUnchanged("x", released, null) }
        assertEquals(1760532702000L, IndieGalaFiles.releasedAt(released.copy(date = "")))
        assertEquals(IndieGalaFiles.releasedAt(released), IndieGalaFiles.releasedAt(released.copy(date = "15 Oct 2025")))
        assertNull(IndieGalaFiles.releasedAt(IndieGalaVersion("beta", "win", true, "soon")))
    }

    @Test
    fun mainProgramIsNotAHelper() {
        fun files(vararg names: String) = names.map { IndieGalaFile(it, 10, "", emptyList()) }
        assertEquals("DieYoung.exe", IndieGalaFiles.mainProgram(files("Engine/Extras/Redist/UE4PrereqSetup_x64.exe", "DieYoung/Binaries/Win64/DieYoung-Win64-Shipping.exe", "DieYoung.exe"), "Die Young: Prologue"))
        assertEquals("Last Room.exe", IndieGalaFiles.mainProgram(files("UnityCrashHandler64.exe", "Config.exe", "Last Room.exe"), "Last Room"))
        assertEquals("setup.exe", IndieGalaFiles.mainProgram(files("setup.exe", "readme.txt"), "Old Game"))
        assertNull(IndieGalaFiles.mainProgram(files("readme.txt"), "x"))
    }

    // ── Install ──────────────────────────────────────────────────────────────

    /** A made-up build served from memory. */
    private inner class Server(val content: Map<String, ByteArray>) {
        val requests = AtomicInteger()
        val spoiled = HashSet<Int>()
        private val answers = HashMap<String, ByteArray>()

        init {
            var id = 0
            val manifest = StringBuilder("Size in Bytes,Chunks,SHA,Flags,File Name\n0,0,${"0".repeat(40)},40,data\n")
            val chunks = StringBuilder("ID,Filepath,Chunk SHA\n")
            for ((name, data) in content) {
                val pieces = data.toList().chunked(IndieGalaFiles.CHUNK).map { it.toByteArray() }
                manifest.append("${data.size},${pieces.size},${IndieGalaInstaller.sha256(data)},0,$name\n")
                pieces.forEachIndexed { i, piece ->
                    val key = "f_${i}_${IndieGalaInstaller.sha256(piece)}"
                    answers[key] = piece
                    chunks.append("${id++},$name,$key\n")
                }
            }
            answers["1760532702_manifest.csv"] = manifest.toString().toByteArray()
            answers["1760532702_manifest_chunks.csv"] = chunks.toString().toByteArray()
        }

        fun installer() = IndieGalaInstaller(retryMs = 1) { url, _ ->
            val name = url.substringAfterLast('/')
            val n = if (name.endsWith(".csv")) -1 else requests.incrementAndGet()
            val body = answers[name]
            when {
                body == null -> IndieGalaFetched(404, ByteArray(0), null)
                n in spoiled -> IndieGalaFetched(200, body.copyOf().also { it[0]++ }, null)
                else -> IndieGalaFetched(200, body, IndieGalaFiles.releasedAt(released))
            }
        }
    }

    private val big = ByteArray(IndieGalaFiles.CHUNK * 2 + 12345) { (it * 31 + it / 977).toByte() }

    @Test
    fun installRetriesResumesAndUpdates() = runBlocking {
        val server = Server(mapOf("game.exe" to big, "data\\empty.txt" to ByteArray(0), "data\\small.bin" to byteArrayOf(1, 2, 3)))
        server.spoiled += 2
        val dir = folder.newFolder("game")
        val plan = server.installer().plan(product(released))
        assertEquals(big.size + 3L, plan.totalBytes)

        // One finished piece from a download that was stopped, and one that was cut short.
        File(dir, "game.exe${IndieGalaInstaller.PART}").writeBytes(big.copyOf(IndieGalaFiles.CHUNK + 500))
        var done = 0L
        server.installer().install(plan, dir) { n, _ -> synchronized(this@IndieGalaTest) { done += n } }
        assertArrayEquals(big, File(dir, "game.exe").readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), File(dir, "data/small.bin").readBytes())
        assertEquals(0L, File(dir, "data/empty.txt").length())
        assertEquals(plan.totalBytes, done)
        assertEquals("three pieces were missing, one came spoiled first", 4, server.requests.get())
        assertFalse(dir.walk().any { it.name.endsWith(IndieGalaInstaller.PART) })

        // Nothing to do the second time; a damaged file is replaced.
        server.installer().install(plan, dir) { _, _ -> }
        assertEquals(4, server.requests.get())
        File(dir, "data/small.bin").writeBytes(byteArrayOf(9, 9, 9))
        server.installer().install(plan, dir) { _, _ -> }
        assertArrayEquals(byteArrayOf(1, 2, 3), File(dir, "data/small.bin").readBytes())
    }

    @Test
    fun aPieceThatNeverArrivesIntactFailsTheInstall() {
        val server = Server(mapOf("game.exe" to byteArrayOf(5, 6)))
        server.spoiled += 1..99
        val dir = folder.newFolder("bad")
        assertThrows(IOException::class.java) { runBlocking { server.installer().install(server.installer().plan(product(released)), dir) { _, _ -> } } }
        assertFalse(File(dir, "game.exe").exists())
    }

    @Test
    fun aLinkInTheFolderDoesNotLeadOutOfIt() {
        val server = Server(mapOf("data\\a.bin" to byteArrayOf(1)))
        val outside = folder.newFolder("outside")
        val dir = folder.newFolder("linked")
        java.nio.file.Files.createSymbolicLink(File(dir, "data").toPath(), outside.toPath())
        assertThrows(IndieGalaUnsafeException::class.java) { runBlocking { server.installer().install(server.installer().plan(product(released)), dir) { _, _ -> } } }
        assertEquals(0, outside.list()!!.size)
    }

    // ── Bundles ──────────────────────────────────────────────────────────────

    private val key = "ABCDE-12345-FGH67"

    @Test
    fun bundleItemsAreToldApart() {
        fun item(raw: String, extra: String = "") = """{"raw":${JSONObject.quote(raw)}$extra}"""
        val answer = JSONObject(
            """{"items":[
            ${item("bundle_item: {'id': 1, 'name': \"Bob's Game\", 'type': 'STEAM', 'app_id': '620', 'serial': '$key', 'download_url': None}")},
            ${item("bundle_item: {'name': 'Free One', 'type': 'INDIEGALA', 'app_id': None, 'serial': None, 'download_url': 'https://content.indiegalacdn.com/a/b.zip'}")},
            ${item("{'name': 'Hidden Key', 'type': 'STEAM', 'app_id': 400}")},
            ${item("{'name': 'Elsewhere', 'type': 'X', 'download_url': 'https://evil.example/indiegala.com/a.exe'}")},
            ${item("", ",\"name\":\"Plain\",\"hasKey\":true,\"key\":\"$key\"")},
            ${item("")}]}""",
        )
        val items = IndieGalaBundles.parseItems("20201023", answer)
        assertEquals(listOf("Bob's Game", "Free One", "Hidden Key", "Elsewhere", "Plain"), items.map { it.name })
        assertEquals(listOf(key, "", "", "", key), items.map { it.steamKey })
        assertEquals(listOf(620, null, 400, null, null), items.map { it.steamAppId })
        assertEquals(listOf("", "https://content.indiegalacdn.com/a/b.zip", "", "", ""), items.map { it.downloadUrl })
        assertEquals(listOf(true, false, true, false, true), items.map { it.isSteam })
        assertFalse("a key must never reach a log", items.toString().contains(key))
        assertThrows(IndieGalaPageException::class.java) { IndieGalaBundles.parseItems("x", JSONObject("{}")) }
    }

    @Test
    fun anUnreadableBundlePageIsNotAnEmptyAccount() {
        assertEquals(listOf(IndieGalaBundle("20201023", "Hump Day")), IndieGalaBundles.parseList(JSONObject("""{"known":true,"bundles":[{"id":"20201023","name":"Hump Day"},{"id":"a/../b","name":"x"}]}""")))
        assertEquals(0, IndieGalaBundles.parseList(JSONObject("""{"known":true,"bundles":[]}""")).size)
        assertThrows(IndieGalaPageException::class.java) { IndieGalaBundles.parseList(JSONObject("""{"error":"x"}""")) }
        assertThrows(IndieGalaPageException::class.java) { IndieGalaBundles.parseList(JSONObject("""{"known":true,"locked":true}""")) }
    }

    @Test
    fun onlyIndieGalasOwnAddressesAreUsed() {
        assertEquals("https://www.indiegala.com/x", IndieGalaBundles.ownUrl("/x"))
        assertEquals("https://content.indiegalacdn.com/x", IndieGalaBundles.ownUrl("//content.indiegalacdn.com/x"))
        for (bad in listOf("http://www.indiegala.com/x", "https://notindiegala.com/x", "https://indiegala.com.evil.example/", "https://indiegala.com@evil.example/", "javascript:1", "", "//evil.example")) {
            assertNull(bad, IndieGalaBundles.ownUrl(bad))
        }
    }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.ZipOutputStream(out).use { zip ->
            for ((name, data) in files) { zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(data); zip.closeEntry() }
        }
    }.toByteArray()

    private fun installArchive(data: ByteArray, dir: File, ranges: Boolean = true, froms: MutableList<Long> = ArrayList()): Long {
        var bytes = 0L
        runBlocking {
            IndieGalaArchive.install(
                "https://www.indiegala.com/f", "My Game!", dir,
                open = { url, from ->
                    froms += from
                    val part = ranges && from in 1 until data.size
                    val done = ranges && from == data.size.toLong()
                    okhttp3.Response.Builder().request(okhttp3.Request.Builder().url(url).build()).protocol(okhttp3.Protocol.HTTP_1_1).message("")
                        .code(if (done) 416 else if (part) 206 else 200)
                        .apply { if (part) header("Content-Range", "bytes $from-${data.size - 1}/${data.size}") else if (done) header("Content-Range", "bytes */${data.size}") }
                        .body(okhttp3.ResponseBody.create(null, if (done) ByteArray(0) else if (part) data.copyOfRange(from.toInt(), data.size) else data)).build()
                },
                onTotal = { assertEquals(data.size.toLong(), it) }, onBytes = { n, _ -> bytes += n }, onUnpack = {},
            )
        }
        return bytes
    }

    @Test
    fun aBundleDownloadIsContinuedAndUnpacked() {
        val data = zip("My Game/game.exe" to big, "My Game/data/a.txt" to byteArrayOf(1))
        for ((ranges, held) in listOf(true to 1000, true to data.size, false to 1000, true to 0)) {
            val dir = folder.newFolder("bundle-$ranges-$held")
            File(dir, ".pocketrig-download").writeBytes(data.copyOf(held))
            val froms = ArrayList<Long>()
            assertEquals(data.size.toLong(), installArchive(data, dir, ranges, froms))
            assertEquals(listOf(held.toLong()), froms)
            assertArrayEquals(big, File(dir, "game.exe").readBytes())
            assertEquals(setOf("game.exe", "data"), dir.list()!!.toSet())
        }
        val single = folder.newFolder("single")
        installArchive("MZ program".toByteArray(), single)
        assertEquals(listOf("My Game.exe"), single.list()!!.toList())
    }

    @Test
    fun aBundleDownloadThatIsNoGameIsRefusedAndLeavesNothing() {
        val outside = File(folder.root, "evil.exe")
        for ((name, data) in mapOf(
            "page" to "<html>sign in</html>".toByteArray(), "rar" to "Rar!....".toByteArray(),
            "noprogram" to zip("readme.txt" to byteArrayOf(1)), "escape" to zip("../../evil.exe" to byteArrayOf(1)),
        )) {
            val dir = folder.newFolder(name)
            assertThrows(name, IOException::class.java) { installArchive(data, dir) }
            assertEquals(name, 0, dir.list()!!.size)
        }
        assertFalse(outside.exists())
    }

    /** Writes the page scripts out for tools that try them in a browser. */
    @Test
    fun exportPageScripts() {
        val target = System.getenv("INDIEGALA_SCRIPTS")
        assumeTrue(target != null)
        File(target, "list.js").writeText(IndieGalaBundles.LIST_SCRIPT)
        File(target, "contents.js").writeText(IndieGalaBundles.contentsScript("20201023"))
    }

    /** Against IndieGala itself: INDIEGALA_LIVE names a folder to install a real freebie into. */
    @Test
    fun liveInstall() = runBlocking {
        val target = System.getenv("INDIEGALA_LIVE")
        assumeTrue(target != null)
        suspend fun live(slug: String): IndieGalaProduct {
            val data = JSONObject(String(IndieGalaApi.get("https://developers.indiegala.com/get_product_info?dev_id=freebies&prod_name=$slug", 1 shl 24).body)).getJSONObject("product_data")
            return IndieGalaProduct.fromJson(
                JSONObject().put("prod_id_key_name", data.getString("id_key_name")).put("prod_dev_namespace", "freebies").put("prod_slugged_name", slug)
                    .put("prod_name", data.getString("name")).put("version", data.getJSONArray("version")),
            )!!
        }
        for (slug in listOf("battle-ram", "best-plumber")) {
            val product = live(slug)
            val plan = IndieGalaInstaller().plan(product)
            var done = 0L
            val lock = Any()
            val at = System.currentTimeMillis()
            IndieGalaInstaller().install(plan, File(target, slug)) { n, _ -> synchronized(lock) { done += n } }
            println("LIVE $slug ${plan.version.version} $done of ${plan.totalBytes} in ${System.currentTimeMillis() - at} ms, starts ${IndieGalaFiles.mainProgram(plan.files, product.name)}, details ${IndieGalaApi.start(product)}")
            assertEquals(plan.totalBytes, done)
        }
        for (slug in listOf("my-darkest-witch", "ancient-evil", "last-room", "die-young-prologue", "exit-limbo-opening", "mysterious-house")) {
            val result = runCatching { live(slug).let { p -> IndieGalaInstaller().plan(p).let { "${it.files.size} files, starts ${IndieGalaFiles.mainProgram(it.files, p.name)}" } } }
            println("LIVE $slug ${result.getOrElse { it.toString() }}")
            if (slug == "my-darkest-witch") assertTrue(result.exceptionOrNull() is IndieGalaUnsafeException)
        }
    }
}
