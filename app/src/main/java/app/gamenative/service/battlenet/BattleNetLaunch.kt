package app.gamenative.service.battlenet

import com.winlator.core.WineRegistryEditor
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * What a Blizzard game started without the Battle.net app needs, ported from DroidDeck (GPL-3.0):
 * the app's launch options for the game, under
 * `HKCU\Software\Blizzard Entertainment\Battle.net\Launch Options\<code>`, with the private ones
 * protected the way Wine's DPAPI does it. A game's sign-in reads them all and fails on a missing one.
 */
object BattleNetLaunch {
    private const val OPTIONS_KEY = "Software\\Blizzard Entertainment\\Battle.net\\Launch Options\\"

    /** The Battle.net app's own options, which games fall back to; a missing key crashes their sign-in. */
    private const val APP_CODE = "BNA"

    /** The entropy the Battle.net app passes to CryptProtectData. */
    internal val ENTROPY = byteArrayOf(
        0xc8.toByte(), 0x76, 0xf4.toByte(), 0xae.toByte(), 0x4c, 0x95.toByte(), 0x2e, 0xfe.toByte(),
        0xf2.toByte(), 0xfa.toByte(), 0x0f, 0x54, 0x19, 0xc0.toByte(), 0x9c.toByte(), 0x43,
    )

    /** Games whose 64-bit version stops in its sign-in library under Wine while the 32-bit one runs. */
    private val THIRTY_TWO_BIT = setOf("s1")

    /** How a game is started, relative to its install folder and with forward slashes. */
    class Start(val executable: String, val folder: String, val arguments: List<String>)

    /** The way the Battle.net app starts [title], from the game's own product configuration. */
    fun start(title: BattleNetTitles.Title, layout: JSONObject): Start? {
        fun path(name: String) = layout.optString(name).replace('\\', '/').trim('/')
        val file = path("exe32").takeIf { title.product in THIRTY_TWO_BIT && it.isNotEmpty() } ?: path("exe")
        if (file.isEmpty()) return null
        val folder = path("subfolder")
        val arguments = LinkedHashSet<String>()
        layout.optString("sso").takeIf { it.isNotEmpty() }?.let(arguments::add)
        if (title.code.startsWith("WoW")) arguments += "-launcherlogin"
        val own = layout.optJSONArray("args") ?: JSONArray()
        for (i in 0 until own.length()) own.optString(i).takeIf { it.isNotEmpty() }?.let(arguments::add)
        if (title.product == "wow_anniversary") arguments += "-initialgamemode=bccfresh"
        return Start(
            executable = if (folder.isEmpty()) file else "$folder/$file",
            folder = folder,
            arguments = arguments.toList() + listOf("-uid", if (title.product == "wowf") "wowf" else title.uid),
        )
    }

    /** The Windows user Wine mixes into its protection key: the one whose folder the prefix has. */
    fun windowsUser(driveC: File): String {
        val users = File(driveC, "users").listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.equals("Public", ignoreCase = true) }.map { it.name }.sorted()
        return if (users.isEmpty() || ImageFs.USER in users) ImageFs.USER else users.first()
    }

    /**
     * Writes [title]'s launch options into the prefix's user hive. The old key goes first, so a
     * value left from an earlier launch or account never mixes with this one's.
     */
    fun writeOptions(
        userReg: File,
        title: BattleNetTitles.Title,
        account: BattleNetAuth.Account,
        ticket: String,
        locale: String,
        user: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ) {
        fun protect(text: String) = WineDpapi.protect(text.toByteArray(Charsets.UTF_8), ENTROPY, user)
        val country = account.country.ifEmpty { country(Locale.getDefault()) }
        val accountId = BattleNetAuth.accountOf(ticket).trimStart('0').ifEmpty { "0" }
        // The app's own order and spacing, so written out rather than built with JSONObject.
        val state = "{\"account_country\":${JSONObject.quote(country)},\"account_id\":$accountId," +
            "\"game_account\":{\"has_game_time\":false,\"id\":0,\"is_trial\":false,\"name\":\"\",\"region\":\"\"}," +
            "\"igr_detected\":false,\"ratings_board_min_age\":0,\"timestamp\":$nowSeconds}"
        val region = BattleNetAuth.regionOf(ticket).uppercase(Locale.ROOT)
        val key = OPTIONS_KEY + title.code
        WineRegistryEditor(userReg).use { registry ->
            registry.setCreateKeyIfNotExist(true)
            registry.removeKey(key)
            registry.setHexValue(key, "ACCOUNT", protect(account.email))
            registry.setHexValue(key, "ACCOUNT_STATE", protect(state))
            registry.setStringValue(key, "ACCOUNT_TS", nowSeconds.toString())
            registry.setStringValue(key, "CONNECTION_STRING", "")
            registry.setStringValue(key, "GAME_ACCOUNT", "")
            registry.setStringValue(key, "LAUNCH_64BIT", "false")
            registry.setStringValue(key, "LOCALE", locale)
            registry.setStringValue(key, "LOCALE_AUDIO", locale)
            registry.setStringValue(key, "REGION", region)
            registry.setHexValue(key, "WEB_TOKEN", protect(ticket))
            registry.setStringValue(OPTIONS_KEY + APP_CODE, "REGION", region)
        }
    }

    /** Takes [title]'s launch options, and the ticket in them, out of the prefix. */
    fun clearOptions(userReg: File, title: BattleNetTitles.Title) {
        if (userReg.isFile) WineRegistryEditor(userReg).use { it.removeKey(OPTIONS_KEY + title.code) }
    }

    /** The three-letter country the account page would give. */
    private fun country(locale: Locale): String =
        runCatching { locale.isO3Country }.getOrNull()?.uppercase(Locale.ROOT)?.takeIf { it.length == 3 } ?: "USA"

    private val LOCALES = listOf(
        "enUS", "enGB", "esMX", "esES", "ptBR", "ptPT", "frFR", "deDE", "itIT", "ruRU", "jaJP", "koKR", "plPL", "trTR",
        "zhTW", "zhCN", "thTH", "arSA",
    )

    /** Blizzard's name for [locale]; the installer falls back when a game does not come in it. */
    fun localeTag(locale: Locale = Locale.getDefault()): String {
        val language = locale.language.lowercase(Locale.ROOT)
        val country = locale.country.uppercase(Locale.ROOT)
        if (language == "zh") return if (locale.script.equals("Hant", true) || country in setOf("TW", "HK", "MO")) "zhTW" else "zhCN"
        return LOCALES.firstOrNull { it == language + country } ?: LOCALES.firstOrNull { it.startsWith(language) } ?: "enUS"
    }
}
