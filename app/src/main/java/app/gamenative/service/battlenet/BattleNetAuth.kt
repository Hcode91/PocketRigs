package app.gamenative.service.battlenet

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import app.gamenative.Crypto
import java.io.File
import java.util.Locale
import org.json.JSONObject
import timber.log.Timber

/**
 * Battle.net's web sign-in, ported from DroidDeck (GPL-3.0). Its login page, opened for a game's
 * code, ends on a redirect to `http://localhost:0/?ST=<region>-<hex>-<account>`: the ticket a
 * Blizzard game takes from the Battle.net app to sign in. A game takes only a ticket made for its
 * own code, so each game is signed in once; the ticket is then kept, encrypted, for later launches.
 */
object BattleNetAuth {
    /** The code the account itself is signed in with. */
    const val ACCOUNT_CODE = "WoW"

    private const val FILE = "battlenet_account"
    private val TICKET = Regex("^[A-Z]{2}-[0-9a-fA-F]{32}-[0-9]+$")
    private val EU = setOf(
        "AD", "AL", "AT", "BA", "BE", "BG", "BY", "CH", "CY", "CZ", "DE", "DK", "EE", "ES", "FI", "FO", "FR", "GB", "GI", "GR", "HR",
        "HU", "IE", "IS", "IT", "LI", "LT", "LU", "LV", "MC", "MD", "ME", "MK", "MT", "NL", "NO", "PL", "PT", "RO", "RS", "RU", "SE",
        "SI", "SK", "SM", "UA", "VA", "TR", "IL", "SA", "AE", "QA", "KW", "BH", "OM", "JO", "LB", "EG", "MA", "DZ", "TN", "ZA", "NG", "KE",
    )

    data class Account(
        val region: String,
        val accountId: String,
        val battleTag: String = "",
        val email: String = "",
        val country: String = "",
        /** Game code to ticket. */
        val tickets: Map<String, String> = emptyMap(),
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("region", region).put("account", accountId).put("battleTag", battleTag)
            .put("email", email).put("country", country).put("tickets", JSONObject(tickets))

        companion object {
            fun fromJson(json: JSONObject): Account {
                val saved = json.optJSONObject("tickets") ?: JSONObject()
                return Account(
                    json.getString("region"), json.getString("account"), json.optString("battleTag"),
                    json.optString("email"), json.optString("country"),
                    saved.keys().asSequence().associateWith { saved.getString(it) },
                )
            }
        }
    }

    // ── Login page ───────────────────────────────────────────────────────────

    private fun host(region: String): String = if (region == "cn") "account.battlenet.com.cn" else "$region.battle.net"

    fun loginUrl(region: String, code: String): String =
        "https://${host(region)}/login/${if (region == "cn") "zh" else "en"}/?externalChallenge=login&app=$code"

    fun defaultRegion(locale: Locale = Locale.getDefault()): String = when (locale.country.uppercase(Locale.ROOT)) {
        "CN" -> "cn"
        "KR", "TW", "HK", "MO" -> "kr"
        in EU -> "eu"
        else -> "us"
    }

    private fun endpoint(url: String?): java.net.URI? = runCatching { java.net.URI(url) }.getOrNull()
        ?.takeIf { it.scheme.equals("http", ignoreCase = true) && it.host.equals("localhost", ignoreCase = true) && it.port == 0 }

    /** Whether [url] is the address the login ends on, with or without a ticket. */
    fun isRedirect(url: String?): Boolean = endpoint(url) != null

    fun ticket(url: String?): String? = endpoint(url)?.rawQuery.orEmpty().split('&')
        .firstOrNull { it.startsWith("ST=") }?.removePrefix("ST=")?.trim()?.takeIf { TICKET.matches(it) }

    /** The ticket's region as a version-server region. */
    fun regionOf(ticket: String): String = when (val region = ticket.take(2).lowercase(Locale.ROOT)) {
        "us", "eu", "kr", "cn" -> region
        "tw" -> "kr"
        else -> "us"
    }

    fun accountOf(ticket: String): String = ticket.substringAfterLast('-')

    // ── Saved account ────────────────────────────────────────────────────────

    @Volatile private var cached: Account? = null

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    @Synchronized
    fun account(context: Context): Account? {
        cached?.let { return it }
        val file = file(context)
        if (!file.isFile) return null
        return runCatching { Account.fromJson(JSONObject(String(Crypto.decrypt(file.readBytes())))) }
            .onFailure { Timber.w("Battle.net account could not be read: ${it.javaClass.simpleName}") }
            .getOrNull()?.also { cached = it }
    }

    private fun write(context: Context, account: Account) {
        val file = file(context)
        val staged = File(file.path + ".tmp")
        staged.writeBytes(Crypto.encrypt(account.toJson().toString().toByteArray()))
        check(staged.renameTo(file)) { "The Battle.net account could not be saved" }
        cached = account
    }

    /** Keeps the [ticket] made for [code]. A ticket of another account than the saved one is refused. */
    @Synchronized
    fun save(context: Context, code: String, ticket: String) {
        val old = account(context)
        if (old != null && old.accountId != accountOf(ticket)) {
            clearWebSession()
            error("that is a different Battle.net account. Sign out of the first one to switch")
        }
        val account = old ?: Account(regionOf(ticket), accountOf(ticket))
        write(context, account.copy(tickets = account.tickets + (code to ticket)))
    }

    @Synchronized
    fun saveProfile(context: Context, battleTag: String, email: String, country: String) {
        val old = account(context) ?: return
        val updated = old.copy(
            battleTag = battleTag.ifEmpty { old.battleTag },
            email = email.ifEmpty { old.email },
            country = country.ifEmpty { old.country },
        )
        if (updated != old) write(context, updated)
    }

    @Synchronized
    fun signOut(context: Context) {
        file(context).delete()
        cached = null
        clearWebSession()
    }

    // ── Web session ──────────────────────────────────────────────────────────

    private val SESSION_URLS = listOf(
        "https://us.battle.net/login/", "https://eu.battle.net/login/", "https://kr.battle.net/login/",
        "https://account.battle.net/", "https://us.account.battle.net/", "https://eu.account.battle.net/",
        "https://kr.account.battle.net/", "https://oauth.battle.net/", "https://identity.battle.net/", "https://battle.net/",
        "https://account.battlenet.com.cn/", "https://www.battlenet.com.cn/",
    )

    /** Signs the in-app browser out of Blizzard, so the next sign-in shows the login form. */
    fun clearWebSession() = expire(SESSION_URLS, parentDomain = true)

    /**
     * Clears only the game login's own cookies, not the account page's, so it shows a login for the
     * game's code instead of sending a live session on to the account page.
     */
    fun clearTicketSession(region: String) = expire(listOf("https://${host(region)}/login/"), parentDomain = false)

    private fun expire(urls: List<String>, parentDomain: Boolean) {
        runCatching {
            val cookies = CookieManager.getInstance()
            for (url in urls) {
                val host = Uri.parse(url).host.orEmpty()
                val parent = if (host.endsWith("battlenet.com.cn")) ".battlenet.com.cn" else ".battle.net"
                val domains = listOfNotNull("", "; Domain=$host", "; Domain=$parent".takeIf { parentDomain })
                val segments = Uri.parse(url).pathSegments
                val paths = (0..segments.size).map { "/" + segments.take(it).joinToString("/") }.flatMap { listOf(it, "$it/") }
                    .map { it.replace("//", "/") }.distinct()
                val names = cookies.getCookie(url).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
                for (name in names) for (path in paths) for (domain in domains) {
                    cookies.setCookie(url, "$name=; Max-Age=0; Path=$path$domain; Secure")
                }
            }
            cookies.flush()
        }.onFailure { Timber.w(it, "Battle.net cookies could not be cleared") }
    }

    /** The web view's user agent without the parts that name it as embedded, which Blizzard's login turns away. */
    fun browserUserAgent(webView: String): String =
        webView.replace(Regex(" Build/[^;)]*"), "").replace("; wv)", ")").replace(" Version/4.0", "")
}
