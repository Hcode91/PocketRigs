package app.gamenative.service.indiegala

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import app.gamenative.Crypto
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/** One upload of a game, as IndieGala lists it. */
data class IndieGalaVersion(val version: String, val os: String, val enabled: Boolean, val date: String) {
    fun toJson(): JSONObject = JSONObject().put("version", version).put("os", os).put("enabled", if (enabled) 1 else 0).put("date", date)

    companion object {
        fun fromJson(json: JSONObject) = IndieGalaVersion(
            json.optString("version"), json.optString("os"), json.optInt("enabled") == 1, json.optString("date"),
        )
    }
}

/** A game in the account's library, with the ids its files are stored under. */
data class IndieGalaProduct(
    val id: String,
    val namespace: String,
    val slug: String,
    val name: String,
    val developer: String = "",
    val image: String = "",
    val cover: String = "",
    val versions: List<IndieGalaVersion> = emptyList(),
) {
    private fun art(kind: String, file: String): String =
        if (IMAGE.matches(file)) "https://www.indiegalacdn.com/imgs/devs/$namespace/products/$id/$kind/$file" else ""

    val imageUrl: String get() = art("prodmain", image)
    val coverUrl: String get() = art("prodcover", cover)

    /**
     * The Windows build IndieGala has switched on. Never simply the newest: the lists also hold
     * disabled uploads, some of them strangers' tests of IndieGala's own security.
     */
    fun liveVersion(): IndieGalaVersion? = versions
        .filter { it.enabled && it.os == "win" && SEGMENT.matches(it.version) && it.version != "None" }
        .maxByOrNull { it.date }

    fun toJson(): JSONObject = JSONObject()
        .put("prod_id_key_name", id).put("prod_dev_namespace", namespace).put("prod_slugged_name", slug).put("prod_name", name)
        .put("prod_dev_username", developer).put("prod_dev_image", image).put("prod_dev_cover", cover)
        .put("version", JSONArray(versions.map { it.toJson() }))

    companion object {
        /** What may become a part of a download address. */
        private val SEGMENT = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}")
        private val IMAGE = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9]{2,5}")

        private fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name)

        /** Null for an entry whose ids could not be used safely. */
        fun fromJson(json: JSONObject): IndieGalaProduct? {
            val list = json.optJSONArray("version") ?: JSONArray()
            val product = IndieGalaProduct(
                id = json.text("prod_id_key_name"),
                namespace = json.text("prod_dev_namespace"),
                slug = json.text("prod_slugged_name"),
                name = json.text("prod_name"),
                developer = json.text("prod_dev_username"),
                image = json.text("prod_dev_image"),
                cover = json.text("prod_dev_cover"),
                versions = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(IndieGalaVersion::fromJson) },
            )
            return product.takeIf { p -> p.name.isNotBlank() && listOf(p.id, p.namespace, p.slug).all(SEGMENT::matches) }
        }
    }
}

/** How a game asks to be started, where its developer has said. */
data class IndieGalaStart(val executable: String, val arguments: List<String>)

class IndieGalaFetched(val code: Int, val body: ByteArray, val lastModified: Long?)

/**
 * IndieGala's own services, used the way its IGClient does. The protocol follows FreeCarnival
 * (GPL-3.0); signing in through the website follows Lacro59's Playnite plugin (MIT).
 */
object IndieGalaApi {
    const val LOGIN_URL = "https://www.indiegala.com/login"

    private const val SITE = "https://www.indiegala.com"
    private const val USER_INFO = "$SITE/login_new/user_info"
    private const val PRODUCT_INFO = "https://developers.indiegala.com/get_product_info"
    private const val AGENT = "galaClient"
    private const val FILE = "indiegala_account"
    private const val FRESH_MS = 10 * 60_000L

    class Account(val name: String, val cookies: String)
    class Library(val name: String, val products: List<IndieGalaProduct>)

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = IndieGalaInstaller.WORKERS })
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private val direct = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    // ── Account ──────────────────────────────────────────────────────────────

    @Volatile private var cached: Account? = null
    @Volatile private var library: Pair<Long, Library>? = null

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    @Synchronized
    fun account(context: Context): Account? {
        cached?.let { return it }
        val file = file(context)
        if (!file.isFile) return null
        return runCatching { JSONObject(String(Crypto.decrypt(file.readBytes()))).let { Account(it.optString("name"), it.getString("cookies")) } }
            .onFailure { Timber.w("IndieGala account could not be read: ${it.javaClass.simpleName}") }
            .getOrNull()?.also { cached = it }
    }

    @Synchronized
    fun save(context: Context, account: Account) {
        val file = file(context)
        val staged = File(file.path + ".tmp")
        staged.writeBytes(Crypto.encrypt(JSONObject().put("name", account.name).put("cookies", account.cookies).toString().toByteArray()))
        check(staged.renameTo(file)) { "The IndieGala account could not be saved" }
        cached = account
        library = null
    }

    @Synchronized
    fun signOut(context: Context) {
        file(context).delete()
        cached = null
        library = null
        IndieGalaBundles.forget(context)
        clearWebSession()
    }

    /** The website's session as the in-app browser holds it. */
    fun webCookies(): String = CookieManager.getInstance().getCookie(SITE).orEmpty()

    fun clearWebSession() {
        runCatching {
            val cookies = CookieManager.getInstance()
            for (url in listOf("$SITE/", "$SITE/login", "https://indiegala.com/")) {
                val host = Uri.parse(url).host
                val names = cookies.getCookie(url).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
                for (name in names) for (domain in listOf("", "; Domain=$host", "; Domain=.indiegala.com")) for (path in listOf("/", "/login")) {
                    cookies.setCookie(url, "$name=; Max-Age=0; Path=$path$domain; Secure")
                }
            }
            cookies.flush()
        }.onFailure { Timber.w(it, "IndieGala cookies could not be cleared") }
    }

    // ── Library ──────────────────────────────────────────────────────────────

    /** The account's name and games, or null when [body] is a signed-out answer. */
    internal fun parseLibrary(body: String): Library? {
        val json = JSONObject(body)
        if (json.optString("status") != "success" || json.optString("user_found") != "true") return null
        val list = json.optJSONObject("showcase_content")?.optJSONObject("content")?.optJSONArray("user_collection") ?: JSONArray()
        val name = listOf("_indiegala_username", "_indiegala_user_email").firstNotNullOfOrNull { key ->
            json.optString(key).takeIf { it.isNotBlank() && !json.isNull(key) }
        }.orEmpty()
        return Library(name, (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(IndieGalaProduct::fromJson) }.distinctBy { it.id })
    }

    /** Asks IndieGala who [cookies] belong to; null when nobody is signed in with them. */
    suspend fun library(cookies: String): Library? {
        val answer = get(USER_INFO, 64 shl 20, cookies)
        if (answer.code != 200) throw IOException("IndieGala answered ${answer.code}")
        return runCatching { parseLibrary(String(answer.body)) }.getOrElse { throw IOException("IndieGala's answer could not be read") }
    }

    /** The signed-in account's library, read again when older than ten minutes or when [force]d. */
    suspend fun library(context: Context, force: Boolean): Library {
        library?.takeIf { !force && System.currentTimeMillis() - it.first < FRESH_MS }?.let { return it.second }
        val account = withContext(Dispatchers.IO) { account(context) } ?: error("Sign in to IndieGala first")
        val answer = library(account.cookies) ?: error("IndieGala has signed you out. Sign out in PocketRig and in again")
        library = System.currentTimeMillis() to answer
        return answer
    }

    /** The program a developer named for [product], or null; most freebies name none. */
    suspend fun start(product: IndieGalaProduct): IndieGalaStart? {
        val url = PRODUCT_INFO.toHttpUrl().newBuilder()
            .addQueryParameter("dev_id", product.namespace).addQueryParameter("prod_name", product.slug).build().toString()
        val answer = get(url, 16 shl 20)
        return if (answer.code == 200) parseStart(String(answer.body), product.slug) else null
    }

    internal fun parseStart(body: String, slug: String): IndieGalaStart? {
        val data = runCatching { JSONObject(body).optJSONObject("product_data") }.getOrNull() ?: return null
        fun text(name: String) = if (data.isNull(name)) "" else data.optString(name).trim()
        // IGClient installs into a folder named after the game, and the path starts with it.
        val path = IndieGalaFiles.safePath(text("exe_path"))?.let { if (it.startsWith("$slug/", ignoreCase = true)) it.drop(slug.length + 1) else it } ?: return null
        val arguments = text("args").split(if ('$' in text("args")) Regex("\\$") else Regex("\\s+"))
            .map { it.trim() }.filter { arg -> arg.isNotEmpty() && arg.none { it == '"' || it.isISOControl() } }
        return IndieGalaStart(path, arguments)
    }

    // ── Requests ─────────────────────────────────────────────────────────────

    /**
     * Opens one of IndieGala's own addresses from byte [from] on. Redirects are followed here so the
     * account's cookies go only to indiegala.com, and only over HTTPS.
     */
    suspend fun open(context: Context, url: String, from: Long = 0, method: String = "GET"): Response = withContext(Dispatchers.IO) {
        val account = account(context)
        var next = url
        repeat(6) {
            val address = next.toHttpUrl()
            if (!address.isHttps) throw IOException("IndieGala pointed to an address that isn't secure")
            val request = Request.Builder().url(address).method(method, null).header("User-Agent", AGENT)
            if (from > 0) request.header("Range", "bytes=$from-")
            if (address.host == "indiegala.com" || address.host.endsWith(".indiegala.com")) account?.let { request.header("Cookie", it.cookies) }
            val response = direct.newCall(request.build()).execute()
            if (!response.isRedirect) return@withContext response
            next = response.use { it.header("Location")?.let(address::resolve)?.toString() } ?: throw IOException("IndieGala sent an address that can't be used")
        }
        throw IOException("IndieGala keeps redirecting")
    }

    /** The web view's user agent without the marks of an embedded browser, which some pages turn away. */
    fun browserUserAgent(webView: String): String =
        webView.replace(Regex(" Build/[^;)]*"), "").replace("; wv)", ")").replace(" Version/4.0", "")

    /** Fetches [url], refusing an answer longer than [limit]. Cancelling the coroutine stops the request. */
    suspend fun get(url: String, limit: Int, cookies: String? = null): IndieGalaFetched = suspendCancellableCoroutine { next ->
        val request = Request.Builder().url(url).header("User-Agent", AGENT).apply { cookies?.let { header("Cookie", it) } }.build()
        val call = http.newCall(request)
        next.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = next.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val answer = runCatching {
                    response.use {
                        val source = it.body?.source() ?: throw IOException("empty answer")
                        if (source.request(limit + 1L)) throw IOException("the answer is larger than expected")
                        IndieGalaFetched(it.code, source.readByteArray(), it.headers.getDate("Last-Modified")?.time)
                    }
                }
                answer.fold({ next.resume(it) }, { next.resumeWithException(it) })
            }
        })
    }
}
