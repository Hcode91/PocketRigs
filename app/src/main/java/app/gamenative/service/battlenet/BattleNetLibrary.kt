package app.gamenative.service.battlenet

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Reads the signed-in account's BattleTag and games from Blizzard's own account page, the way
 * DroidDeck (GPL-3.0) does: the page is opened off screen with the login's cookies, and asked from
 * the inside, as its own scripts do.
 */
object BattleNetLibrary {
    const val ACCOUNT_URL = "https://account.battle.net/oauth2/authorization/account-settings"

    private const val TIMEOUT_MS = 60_000L
    private const val STEP_MS = 500L
    private const val SETTLE_STEPS = 20
    private const val LOGIN_STEPS = 6

    class Profile(val battleTag: String, val email: String, val country: String, val games: List<String>)

    /**
     * Whether [url] is the account page itself, past its redirects and login form. The bare root
     * counts only with [root]: the sign-in is through by then, but the page has yet to move on.
     */
    fun onAccountPage(url: String?, root: Boolean = false): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val path = uri.path.orEmpty()
        return uri.host == "account.battle.net" && (root || path.length > 1) && !path.startsWith("/oauth2") &&
            !path.startsWith("/callback") && !path.contains("/login")
    }

    private const val SCRIPT = """(function(){
  window.__prAccount = null;
  (async function(){
    const out = {};
    try {
      const auth = await fetch('/api/', { method: 'POST', credentials: 'include' });
      const state = await auth.json();
      out.authenticated = !!state.authenticated;
      if (out.authenticated) {
        const headers = { 'Content-Type': 'application/json' };
        const xsrf = document.cookie.match(/XSRF-TOKEN=([^;]+)/);
        if (xsrf) headers['X-XSRF-TOKEN'] = xsrf[1];
        const get = async (p) => { const r = await fetch(p, { credentials: 'include', headers }); return r.ok ? await r.json() : { status: r.status }; };
        const details = await get('/api/details');
        out.battleTag = details.battleTag || '';
        out.email = details.email || '';
        out.country = (state.accountCompletion && state.accountCompletion.accountCountry) || details.country || '';
        out.games = await get('/api/games-and-subs');
        out.classic = await get('/api/classic-games');
      }
    } catch (e) { out.error = String(e); }
    window.__prAccount = JSON.stringify(out);
  })();
  return 'started';
})()"""

    /** The profile from the page's answer; throws with a readable reason when it is not usable. */
    internal fun parse(body: String): Profile {
        val json = JSONObject(body)
        check(json.optBoolean("authenticated")) { "Battle.net's account page is signed out. Sign out and in again" }
        fun names(list: JSONArray?): List<String> = (0 until (list?.length() ?: 0))
            .mapNotNull { list?.optJSONObject(it)?.optString("localizedGameName")?.takeIf(String::isNotBlank) }
        // A page that answered without its list is not an account without games.
        val games = json.optJSONObject("games")?.optJSONArray("gameAccounts")
            ?: error("Battle.net did not return your games. Refresh the library to try again")
        return Profile(
            json.optString("battleTag"), json.optString("email"), json.optString("country"),
            names(games) + names(json.optJSONObject("classic")?.optJSONArray("classicGames")),
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun read(context: Context): Profile = withContext(Dispatchers.Main) {
        val web = WebView(context.applicationContext)
        try {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.userAgentString = BattleNetAuth.browserUserAgent(web.settings.userAgentString)
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
            var finished: String? = null
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    finished = url
                }
            }
            web.loadUrl(ACCOUNT_URL)
            val body = withTimeoutOrNull(TIMEOUT_MS) {
                var onLogin = 0
                while (!onAccountPage(finished, root = true)) {
                    // The login form may only be passed through; one that stays means signed out.
                    onLogin = if (finished?.contains("/login") == true && web.url == finished) onLogin + 1 else 0
                    if (onLogin > LOGIN_STEPS) return@withTimeoutOrNull "{\"authenticated\":false}"
                    delay(STEP_MS)
                }
                // The page's own answers are ready once it has moved itself on from the bare root.
                for (step in 0 until SETTLE_STEPS) {
                    if (onAccountPage(web.url)) break
                    delay(STEP_MS)
                }
                web.evaluate(SCRIPT)
                var answer: String? = null
                while (answer == null) {
                    delay(STEP_MS)
                    answer = runCatching { JSONArray("[${web.evaluate("window.__prAccount")}]") }.getOrNull()
                        ?.takeIf { !it.isNull(0) }?.optString(0)?.ifEmpty { null }
                }
                answer
            } ?: error("Battle.net's account page did not answer. Refresh the library to try again")
            parse(body).also { Timber.i("Battle.net account page: ${it.games.size} game(s)") }
        } finally {
            web.stopLoading()
            web.destroy()
        }
    }

    private suspend fun WebView.evaluate(script: String): String? = suspendCancellableCoroutine { next ->
        evaluateJavascript(script) { if (next.isActive) next.resume(it) }
    }
}
