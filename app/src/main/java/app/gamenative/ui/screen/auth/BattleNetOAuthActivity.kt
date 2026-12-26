package app.gamenative.ui.screen.auth

import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import app.gamenative.service.battlenet.BattleNetAuth
import app.gamenative.service.battlenet.BattleNetLibrary
import app.gamenative.service.battlenet.BattleNetLoginGate
import app.gamenative.theme.ThemeManager
import app.gamenative.ui.component.dialog.AuthWebViewDialog
import app.gamenative.ui.theme.PluviaTheme
import timber.log.Timber

/**
 * Blizzard's own login page. The account sign-in opens the account page first, whose session the
 * games list needs, and then the login that hands out a ticket; a game's sign-in opens only the
 * latter. The ticket arrives on a redirect to localhost, which is caught here and never loaded.
 */
class BattleNetOAuthActivity : ComponentActivity() {
    companion object {
        const val EXTRA_REGION = "region"
        const val EXTRA_CODE = "code"
        const val EXTRA_ACCOUNT = "account"
        private const val STATE_TICKET_STEP = "ticket_step"
        private const val STATE_RETRIED = "retried"
    }

    private var finished = false
    private var ticketStep = false
    private var retried = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val region = intent.getStringExtra(EXTRA_REGION) ?: BattleNetAuth.defaultRegion()
        val ticketUrl = BattleNetAuth.loginUrl(region, intent.getStringExtra(EXTRA_CODE) ?: BattleNetAuth.ACCOUNT_CODE)
        val accountFirst = intent.getBooleanExtra(EXTRA_ACCOUNT, false)
        ticketStep = savedInstanceState?.getBoolean(STATE_TICKET_STEP) ?: !accountFirst
        retried = savedInstanceState?.getBoolean(STATE_RETRIED) ?: false

        val client = object : WebViewClient() {
            private fun intercept(url: String?): Boolean {
                if (!BattleNetAuth.isRedirect(url)) return false
                val ticket = BattleNetAuth.ticket(url)
                if (ticket == null) Timber.w("Battle.net's login ended without a ticket")
                close(ticket)
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = intercept(request?.url?.toString())

            // A redirect that answers the form's own POST does not always pass the method above.
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (intercept(url)) view?.stopLoading()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (finished || view == null) return
                if (!ticketStep) {
                    if (!BattleNetLibrary.onAccountPage(url, root = true)) return
                    ticketStep = true
                    view.loadUrl(ticketUrl)
                } else if (BattleNetLibrary.onAccountPage(url) && !retried) {
                    // A live session was sent on to the account page instead of being given a ticket:
                    // the game login's own cookies go, and it asks again.
                    retried = true
                    BattleNetAuth.clearTicketSession(region)
                    view.loadUrl(ticketUrl)
                }
            }
        }

        setContent {
            PluviaTheme(spec = ThemeManager.activeSpec.collectAsState().value) {
                AuthWebViewDialog(
                    isVisible = true,
                    url = if (accountFirst) BattleNetLibrary.ACCOUNT_URL else ticketUrl,
                    onDismissRequest = { close(null) },
                    customWebViewClient = client,
                    onWebViewCreated = { web ->
                        web.settings.userAgentString = BattleNetAuth.browserUserAgent(web.settings.userAgentString)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
                    },
                )
            }
        }
    }

    private fun close(ticket: String?) {
        if (finished) return
        finished = true
        CookieManager.getInstance().flush()
        BattleNetLoginGate.deliver(ticket)
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_TICKET_STEP, ticketStep)
        outState.putBoolean(STATE_RETRIED, retried)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && !finished) {
            finished = true
            BattleNetLoginGate.deliver(null)
        }
    }
}
