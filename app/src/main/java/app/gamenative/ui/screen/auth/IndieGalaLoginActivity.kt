package app.gamenative.ui.screen.auth

import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.lifecycleScope
import app.gamenative.service.indiegala.IndieGalaApi
import app.gamenative.service.indiegala.IndieGalaLoginGate
import app.gamenative.theme.ThemeManager
import app.gamenative.ui.component.dialog.AuthWebViewDialog
import app.gamenative.ui.theme.PluviaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * IndieGala's own login page. It has no address that marks success, so whenever the page's cookies
 * change IndieGala is asked whether they belong to an account; the screen closes when they do.
 */
class IndieGalaLoginActivity : ComponentActivity() {
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PluviaTheme(spec = ThemeManager.activeSpec.collectAsState().value) {
                AuthWebViewDialog(
                    isVisible = true,
                    url = IndieGalaApi.LOGIN_URL,
                    onDismissRequest = { close(null) },
                    onWebViewCreated = { web ->
                        // Without the marks of an embedded browser, which some sign-in pages turn away.
                        web.settings.userAgentString = web.settings.userAgentString
                            .replace(Regex(" Build/[^;)]*"), "").replace("; wv)", ")").replace(" Version/4.0", "")
                        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
                    },
                )
            }
        }
        lifecycleScope.launch {
            var checked = ""
            while (!finished) {
                delay(2_000)
                val cookies = IndieGalaApi.webCookies()
                if (cookies.isEmpty() || cookies == checked) continue
                try {
                    val library = IndieGalaApi.library(cookies)
                    checked = cookies
                    if (library != null) close(IndieGalaApi.Account(library.name, cookies))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w("IndieGala sign-in check failed: ${e.message}")
                }
            }
        }
    }

    private fun close(account: IndieGalaApi.Account?) {
        if (finished) return
        finished = true
        IndieGalaLoginGate.deliver(account)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) close(null)
    }
}
