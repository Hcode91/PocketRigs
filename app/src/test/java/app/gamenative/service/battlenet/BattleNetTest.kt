package app.gamenative.service.battlenet

import app.gamenative.service.store.BattleNetStoreAdapter
import java.io.File
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BattleNetTest {
    @get:Rule val folder = TemporaryFolder()

    private val ticket = "EU-0123456789abcdef0123456789ABCDEF-00123456"
    private val starcraft = BattleNetTitles.byUid("s1")!!

    // ── Login redirect ───────────────────────────────────────────────────────

    @Test
    fun ticketComesOnlyFromTheLoginsOwnRedirect() {
        assertEquals(ticket, BattleNetAuth.ticket("http://localhost:0/?ST=$ticket&accountId=1"))
        assertNull(BattleNetAuth.ticket("http://localhost:0/?ST=nonsense"))
        assertNull(BattleNetAuth.ticket("https://eu.battle.net/?ST=$ticket"))
        assertTrue(BattleNetAuth.isRedirect("http://localhost:0/?error=1"))
        assertFalse(BattleNetAuth.isRedirect("http://localhost:8080/?ST=$ticket"))
        assertFalse(BattleNetAuth.isRedirect(null))
        assertEquals("eu", BattleNetAuth.regionOf(ticket))
        assertEquals("00123456", BattleNetAuth.accountOf(ticket))
        assertEquals("eu", BattleNetAuth.defaultRegion(Locale.UK))
    }

    @Test
    fun accountPageIsToldFromItsLoginAndRedirects() {
        assertTrue(BattleNetLibrary.onAccountPage("https://account.battle.net/overview"))
        assertTrue(BattleNetLibrary.onAccountPage("https://account.battle.net/", root = true))
        assertFalse(BattleNetLibrary.onAccountPage("https://account.battle.net/"))
        assertFalse(BattleNetLibrary.onAccountPage("https://account.battle.net/oauth2/authorization/account-settings", root = true))
        assertFalse(BattleNetLibrary.onAccountPage("https://eu.account.battle.net/login/en/", root = true))
        assertFalse(BattleNetLibrary.onAccountPage(null))
    }

    @Test
    fun savedAccountSurvivesItsOwnFormat() {
        val account = BattleNetAuth.Account("eu", "42", "Tester#1234", "a@b.c", "GBR", mapOf("WoW" to ticket, "S1" to ticket))
        assertEquals(account, BattleNetAuth.Account.fromJson(JSONObject(account.toJson().toString())))
    }

    // ── Library ──────────────────────────────────────────────────────────────

    @Test
    fun ownedGamesMatchTheAccountPagesNames() {
        fun paid(vararg names: String) = BattleNetTitles.owned(names.toList()).filterNot { it.free }.map { it.uid }
        assertEquals(listOf("wow_forever"), paid("World of Warcraft®: Forever"))
        assertEquals(listOf("wow"), paid("World of Warcraft®: Midnight"))
        assertEquals(listOf("wow_classic", "wow_classic_era", "wow_classic_anniversary"), paid("World of Warcraft Classic"))
        assertEquals(listOf("osi"), paid("Diablo® II: Resurrected™"))
        assertEquals(emptyList<String>(), paid("Something New"))
        assertTrue(BattleNetTitles.owned(emptyList()).map { it.uid }.containsAll(listOf("s1", "hs_beta")))
        assertEquals(BattleNetTitles.all.size, BattleNetTitles.all.map { it.uid }.toSet().size)
    }

    @Test
    fun accountPageAnswerIsReadAndRefusedWhenUnusable() {
        val profile = BattleNetLibrary.parse(
            """{"authenticated":true,"battleTag":"T#1","email":"a@b.c","country":"GBR",
               "games":{"gameAccounts":[{"localizedGameName":"Hearthstone"},{"localizedGameName":""}]},
               "classic":{"classicGames":[{"localizedGameName":"Diablo"}]}}""",
        )
        assertEquals(listOf("Hearthstone", "Diablo"), profile.games)
        assertThrows(IllegalStateException::class.java) { BattleNetLibrary.parse("""{"authenticated":false}""") }
        assertThrows(IllegalStateException::class.java) { BattleNetLibrary.parse("""{"authenticated":true,"games":{"status":503}}""") }
    }

    @Test
    fun latestBuildIsTheRegionsOwn() {
        val table = "Region!STRING:0|BuildConfig!HEX:16|VersionsName!String:0\n## seqn = 1\n" +
            "us|${"a".repeat(32)}|1\neu|${"b".repeat(32)}|1\n"
        assertEquals("b".repeat(32), BattleNetStoreAdapter.latestBuild(table, "eu"))
        assertNull(BattleNetStoreAdapter.latestBuild(table, "kr"))
        assertNull(BattleNetStoreAdapter.latestBuild("", "eu"))
    }

    // ── Launch ───────────────────────────────────────────────────────────────

    @Test
    fun startFollowsTheGamesConfiguration() {
        val start = BattleNetLaunch.start(
            starcraft, JSONObject("""{"subfolder":"","exe":"x86_64/StarCraft.exe","exe32":"x86/StarCraft.exe","args":["-launch"],"sso":""}"""),
        )!!
        assertEquals("x86/StarCraft.exe", start.executable)
        assertEquals(listOf("-launch", "-uid", "s1"), start.arguments)

        val classic = BattleNetLaunch.start(
            BattleNetTitles.byUid("wow_classic_anniversary")!!, JSONObject("""{"subfolder":"_anniversary_/","exe":"WowClassic.exe","sso":"-sso"}"""),
        )!!
        assertEquals("_anniversary_/WowClassic.exe", classic.executable)
        assertEquals("_anniversary_", classic.folder)
        assertEquals(listOf("-sso", "-launcherlogin", "-initialgamemode=bccfresh", "-uid", "wow_classic_anniversary"), classic.arguments)
        assertNull(BattleNetLaunch.start(starcraft, JSONObject()))
    }

    @Test
    fun protectedValuesOpenOnlyForTheirUserAndEntropy() {
        val plain = ticket.toByteArray()
        val blob = WineDpapi.protect(plain, BattleNetLaunch.ENTROPY, "xuser")
        assertArrayEquals(plain, WineDpapi.unprotect(blob, BattleNetLaunch.ENTROPY, "xuser"))
        assertNull(WineDpapi.unprotect(blob, BattleNetLaunch.ENTROPY, "steamuser"))
        assertNull(WineDpapi.unprotect(blob, null, "xuser"))
    }

    @Test
    fun windowsUserIsTheOneThePrefixHas() {
        val driveC = folder.newFolder("drive_c")
        assertEquals("xuser", BattleNetLaunch.windowsUser(driveC))
        File(driveC, "users/Public").mkdirs()
        File(driveC, "users/steamuser").mkdirs()
        assertEquals("steamuser", BattleNetLaunch.windowsUser(driveC))
        File(driveC, "users/xuser").mkdirs()
        assertEquals("xuser", BattleNetLaunch.windowsUser(driveC))
    }

    /** Values of [key] as Wine reads them: wrapped hex lines joined, the last of two equal names winning. */
    private fun values(file: File, key: String): Map<String, String> {
        val header = "[" + key.replace("\\", "\\\\") + "]"
        val lines = file.readText().replace(Regex("\\\\\n\\s*"), "").lines()
        assertEquals("one $key", 1, lines.count { it.startsWith(header) })
        return lines.dropWhile { !it.startsWith(header) }.drop(1).takeWhile { !it.startsWith("[") }
            .filter { it.startsWith("\"") }.associate { it.substring(1, it.indexOf("\"=")) to it.substring(it.indexOf("\"=") + 2) }
    }

    private fun hex(value: String): ByteArray =
        value.removePrefix("hex:").split(',').also { parts -> assertTrue(parts.all { it.length == 2 }) }.map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun launchOptionsAreRewrittenWholeAndLeaveTheRestAlone() {
        val reg = folder.newFile("user.reg")
        val other = "[Software\\\\Wine\\\\Direct3D] 1700000000\n#time=1da0000000000000\n\"renderer\"=\"vulkan\"\n"
        reg.writeText("WINE REGISTRY Version 2\n;; All keys relative to \\\\User\\\\S-1-5-21-0-0-0-1000\n\n#arch=win64\n\n$other")
        val account = BattleNetAuth.Account("eu", "00123456", "T#1", "a@b.c", "GBR", mapOf("S1" to ticket))
        val key = "Software\\Blizzard Entertainment\\Battle.net\\Launch Options\\S1"

        // Twice, with a longer email first, so nothing of the first launch may be left behind.
        BattleNetLaunch.writeOptions(reg, starcraft, account.copy(email = "x".repeat(300)), ticket, "deDE", "xuser", 1)
        BattleNetLaunch.writeOptions(reg, starcraft, account, ticket, "enGB", "xuser", 1700000001)

        val options = values(reg, key)
        assertEquals(
            setOf("ACCOUNT", "ACCOUNT_STATE", "ACCOUNT_TS", "CONNECTION_STRING", "GAME_ACCOUNT", "LAUNCH_64BIT", "LOCALE", "LOCALE_AUDIO", "REGION", "WEB_TOKEN"),
            options.keys,
        )
        assertEquals("\"enGB\"", options["LOCALE"])
        assertEquals("\"EU\"", options["REGION"])
        fun open(name: String) = String(WineDpapi.unprotect(hex(options.getValue(name)), BattleNetLaunch.ENTROPY, "xuser")!!)
        assertEquals(ticket, open("WEB_TOKEN"))
        assertEquals("a@b.c", open("ACCOUNT"))
        val state = JSONObject(open("ACCOUNT_STATE"))
        assertEquals(123456, state.getInt("account_id"))
        assertEquals("GBR", state.getString("account_country"))
        assertEquals("\"EU\"", values(reg, "Software\\Blizzard Entertainment\\Battle.net\\Launch Options\\BNA")["REGION"])
        assertEquals("\"vulkan\"", values(reg, "Software\\Wine\\Direct3D")["renderer"])

        BattleNetLaunch.clearOptions(reg, starcraft)
        assertFalse(reg.readText().contains("WEB_TOKEN"))
        assertEquals("\"vulkan\"", values(reg, "Software\\Wine\\Direct3D")["renderer"])
    }
}
