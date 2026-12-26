package app.gamenative.service.indiegala

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import app.gamenative.Crypto
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

data class IndieGalaBundle(val id: String, val name: String)

/** One thing in a bundle: a Steam key, a download, or something only the website can show. */
data class IndieGalaBundleItem(
    val bundleId: String,
    val name: String,
    val steamAppId: Int? = null,
    val steamKey: String = "",
    val downloadUrl: String = "",
    val imageUrl: String = "",
    val isSteam: Boolean = false,
) {
    /** The id its library entry has when it is a download. */
    val productId: String
        get() = IndieGalaBundles.PREFIX + bundleId + "-" + MessageDigest.getInstance("SHA-256")
            .digest(name.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

    /** Never the key: this ends up in logs. */
    override fun toString() = "IndieGalaBundleItem($bundleId, $name, steam=$isSteam, download=${downloadUrl.isNotEmpty()})"
}

/** The website turned the account away; it has to be looked at in a browser. */
class IndieGalaPageException(message: String) : Exception(message)

/**
 * The account's bundles, read from the library pages of IndieGala's website, since its IGClient
 * service does not have them. What the pages look like follows Lacro59's Playnite plugin (MIT).
 *
 * Reading them has made IndieGala ask other tools' users to verify their account, so nothing is
 * read in the background: the list when the bundles screen opens, a bundle when it is tapped, one
 * request at a time, in the browser session the user signed in with.
 */
object IndieGalaBundles {
    const val PREFIX = "bundle-"
    const val PAGE = "https://www.indiegala.com/library/bundle/1/"

    private const val SITE = "https://www.indiegala.com"
    private const val FILE = "indiegala_downloads"
    private const val STEP_MS = 400L
    private const val TIMEOUT_MS = 60_000L
    private val BUNDLE_ID = Regex("[A-Za-z0-9_-]{1,80}")
    private val STEAM_KEY = Regex("[A-Z0-9]{5}(-[A-Z0-9]{5}){2,4}")

    // ── Reading the pages ────────────────────────────────────────────────────

    /** Runs [body], which sets `out`, inside the page and leaves its answer to be polled for. */
    internal fun script(body: String) = """(function(){
  window.__prBundles = null;
  (async function(){
    const out = {};
    try { $body } catch (e) { out.error = String(e); }
    window.__prBundles = JSON.stringify(out);
  })();
  return 'started';
})()"""

    /** Collects the bundle list, page by page, stopping at the first page without anything new. */
    internal val LIST_SCRIPT = script(
        """
      const seen = {}; out.bundles = [];
      const locked = (d) => /profile locked/i.test(d.body ? d.body.textContent : '');
      const collect = (d) => {
        let added = 0;
        d.querySelectorAll('a[onclick*="BundleContents"]').forEach((a) => {
          const args = [...a.getAttribute('onclick').matchAll(/'([^']*)'/g)].map((m) => m[1]);
          const id = args[1];
          if (!id || seen[id]) return;
          seen[id] = true; added++;
          const text = (a.textContent.trim() || (a.closest('li') || a).textContent).split('\n').map((s) => s.trim()).filter(Boolean);
          out.bundles.push({ id: id, name: text[0] || id });
        });
        return added;
      };
      out.known = !!document.querySelector('.profile-private-page-library-tab-bundle [class*="no-results"]');
      out.locked = locked(document);
      let more = collect(document);
      for (let n = 2; more > 0 && n <= 40; n++) {
        await new Promise((r) => setTimeout(r, 500));
        const r = await fetch('/library/bundle/' + n + '/', { credentials: 'include' });
        if (!r.ok) break;
        const d = new DOMParser().parseFromString(await r.text(), 'text/html');
        if (locked(d)) { out.locked = true; break; }
        more = collect(d);
      }
""",
    )

    internal fun contentsScript(id: String) = script(
        """
      const token = document.querySelector('input[name="csrfmiddlewaretoken"]');
      const cookie = document.cookie.match(/csrf[^=;]*=([^;]+)/i);
      const csrf = token ? token.value : (cookie ? cookie[1] : '');
      const r = await fetch('/library/get-bundle-contents', {
        method: 'POST', credentials: 'include',
        headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest', 'X-CSRFToken': csrf, 'X-CSRF-Token': csrf },
        body: JSON.stringify({ version: ${JSONObject.quote(id)} }),
      });
      out.code = r.status;
      const text = await r.text();
      let html = '';
      try { const j = JSON.parse(text); out.status = j.status; html = j.html || ''; }
      catch (e) {
        // The page is sometimes put into the JSON without escaping its quotes and line breaks.
        const m = text.match(/"status":\s*"(\w+)"[\s\S]*?"html":\s*"([\s\S]*)"\s*\}\s*$/);
        if (m) { out.status = m[1]; html = m[2].replace(/\\"/g, '"').replace(/\\n|\\t|\\r/g, ' ').replace(/\\\//g, '/'); }
      }
      const d = new DOMParser().parseFromString(html, 'text/html');
      const pick = (el, q) => el.querySelector(q);
      out.items = [...d.querySelectorAll('li.profile-private-page-library-subitem')].map((li) => {
        const title = pick(li, '[class*="profile-private-page-library-title"]');
        const serial = pick(li, 'input[class*="key-serial"]');
        const link = pick(li, 'a.bg-gradient-light-blue, a[href*="indiegalacdn"], a[download]');
        const image = pick(li, 'img');
        const pre = pick(li, 'pre');
        return {
          raw: pre ? pre.textContent : '',
          name: title ? title.textContent.trim().split('\n')[0].trim() : '',
          hasKey: !!serial, key: serial ? (serial.value || serial.getAttribute('value') || '') : '',
          download: link ? (link.getAttribute('href') || '') : '',
          image: image ? (image.getAttribute('data-src') || image.getAttribute('data-img-src') || image.getAttribute('src') || '') : '',
        };
      });
""",
    )

    /** A value from the Python dictionary the page carries for each item. */
    internal fun field(raw: String, name: String): String {
        val match = Regex("['\"]${Regex.escape(name)}['\"]\\s*:\\s*(?:u?'((?:\\\\.|[^'\\\\])*)'|u?\"((?:\\\\.|[^\"\\\\])*)\"|([A-Za-z0-9_.-]+))").find(raw) ?: return ""
        val text = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
        return if (match.groupValues[3] == "None") "" else text.replace(Regex("\\\\(.)")) { it.groupValues[1] }.trim()
    }

    internal fun parseList(json: JSONObject): List<IndieGalaBundle> {
        if (json.optBoolean("locked")) throw IndieGalaPageException("IndieGala wants you to verify your account first. Open IndieGala to do it")
        val list = json.optJSONArray("bundles") ?: JSONArray()
        val bundles = (0 until list.length()).mapNotNull { i ->
            val item = list.getJSONObject(i)
            item.optString("id").takeIf(BUNDLE_ID::matches)?.let { IndieGalaBundle(it, item.optString("name").ifBlank { it }) }
        }
        // Only IndieGala saying there are none means none; otherwise the page is one we can't read.
        if (bundles.isEmpty() && !json.optBoolean("known")) throw IndieGalaPageException("IndieGala's bundles page couldn't be read. Open IndieGala to see it")
        return bundles
    }

    internal fun parseItems(bundleId: String, json: JSONObject): List<IndieGalaBundleItem> {
        val list = json.optJSONArray("items") ?: JSONArray()
        if (list.length() == 0) throw IndieGalaPageException("This bundle couldn't be read. Open IndieGala to see it")
        return (0 until list.length()).mapNotNull { i ->
            val item = list.getJSONObject(i)
            val raw = item.optString("raw")
            val name = field(raw, "name").ifEmpty { item.optString("name") }.ifEmpty { return@mapNotNull null }
            val key = listOf(item.optString("key"), field(raw, "serial")).map { it.trim().uppercase(Locale.ROOT) }.firstOrNull(STEAM_KEY::matches).orEmpty()
            val appId = field(raw, "app_id").toIntOrNull()?.takeIf { it > 0 }
            IndieGalaBundleItem(
                bundleId = bundleId,
                name = name,
                steamAppId = appId,
                steamKey = key,
                downloadUrl = listOf(field(raw, "download_url"), item.optString("download")).firstNotNullOfOrNull(::ownUrl).orEmpty(),
                imageUrl = listOf(field(raw, "image_2"), item.optString("image")).firstNotNullOfOrNull(::ownUrl).orEmpty(),
                isSteam = key.isNotEmpty() || item.optBoolean("hasKey") || field(raw, "type").equals("steam", ignoreCase = true),
            )
        }.distinctBy { it.productId }
    }

    /** [url] in full when it is one of IndieGala's own over HTTPS, else null. */
    internal fun ownUrl(url: String): String? {
        val full = when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("/") -> SITE + url
            else -> url
        }
        return full.takeIf { it.startsWith("https://") && isOwnHost(runCatching { java.net.URI(it).host }.getOrNull()) }
    }

    internal fun isOwnHost(host: String?): Boolean =
        host != null && listOf("indiegala.com", "indiegalacdn.com").any { host == it || host.endsWith(".$it") }

    private val one = Mutex()

    suspend fun list(context: Context): List<IndieGalaBundle> = parseList(run(context, LIST_SCRIPT))

    /** What is in [bundleId]; its downloads are added to the IndieGala tab's games. */
    suspend fun contents(context: Context, bundleId: String): List<IndieGalaBundleItem> {
        require(BUNDLE_ID.matches(bundleId))
        val items = parseItems(bundleId, run(context, contentsScript(bundleId)))
        withContext(Dispatchers.IO) { remember(context, items.filter { it.downloadUrl.isNotEmpty() }) }
        return items
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun run(context: Context, script: String): JSONObject = one.withLock {
        val account = withContext(Dispatchers.IO) { IndieGalaApi.account(context) } ?: error("Sign in to IndieGala first")
        withContext(Dispatchers.Main) {
            val cookies = CookieManager.getInstance()
            if (cookies.getCookie(SITE).isNullOrEmpty()) {
                account.cookies.split(';').map { it.trim() }.filter { '=' in it }.forEach { cookies.setCookie(SITE, "$it; Path=/; Secure") }
            }
            val web = WebView(context.applicationContext)
            try {
                web.settings.javaScriptEnabled = true
                web.settings.domStorageEnabled = true
                web.settings.userAgentString = IndieGalaApi.browserUserAgent(web.settings.userAgentString)
                var finished: String? = null
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        finished = url
                    }
                }
                web.loadUrl(PAGE)
                withTimeoutOrNull(TIMEOUT_MS) {
                    while (finished == null) delay(STEP_MS)
                    val path = runCatching { java.net.URI(finished) }.getOrNull()?.takeIf { it.host == "www.indiegala.com" }?.path.orEmpty()
                    if (path.startsWith("/login")) throw IndieGalaPageException("IndieGala has signed you out. Sign out in PocketRig and in again")
                    if (!path.startsWith("/library")) throw IndieGalaPageException("IndieGala didn't show your bundles. Open IndieGala to see why")
                    web.evaluate(script)
                    var answer: String? = null
                    while (answer == null) {
                        delay(STEP_MS)
                        answer = runCatching { JSONArray("[${web.evaluate("window.__prBundles")}]") }.getOrNull()?.takeIf { !it.isNull(0) }?.optString(0)?.ifEmpty { null }
                    }
                    JSONObject(answer).also { if (it.has("error")) Timber.w("IndieGala bundles page: ${it.optString("error")}") }
                } ?: throw IndieGalaPageException("IndieGala didn't answer in time. Try again")
            } finally {
                web.stopLoading()
                web.destroy()
            }
        }
    }

    private suspend fun WebView.evaluate(script: String): String? = suspendCancellableCoroutine { next ->
        evaluateJavascript(script) { if (next.isActive) next.resume(it) }
    }

    // ── Downloads kept for the library ───────────────────────────────────────

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    /** The downloads of every bundle opened so far. Steam keys are never kept. */
    @Synchronized
    fun downloads(context: Context): List<IndieGalaBundleItem> {
        val file = file(context)
        if (!file.isFile) return emptyList()
        return runCatching {
            val list = JSONArray(String(Crypto.decrypt(file.readBytes())))
            (0 until list.length()).map { list.getJSONObject(it) }.map {
                IndieGalaBundleItem(it.getString("bundle"), it.getString("name"), downloadUrl = it.getString("url"), imageUrl = it.optString("image"))
            }
        }.onFailure { Timber.w("IndieGala downloads could not be read: ${it.javaClass.simpleName}") }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun remember(context: Context, found: List<IndieGalaBundleItem>) {
        if (found.isEmpty()) return
        val all = (downloads(context).associateBy { it.productId } + found.associateBy { it.productId }).values
        val list = JSONArray(all.map { JSONObject().put("bundle", it.bundleId).put("name", it.name).put("url", it.downloadUrl).put("image", it.imageUrl) })
        val staged = File(file(context).path + ".tmp")
        staged.writeBytes(Crypto.encrypt(list.toString().toByteArray()))
        check(staged.renameTo(file(context))) { "The bundle's downloads could not be saved" }
    }

    @Synchronized
    fun forget(context: Context) {
        file(context).delete()
    }
}
