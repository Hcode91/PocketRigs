package app.gamenative.service.battlenet

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.gamenative.ui.screen.auth.BattleNetOAuthActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Opens Blizzard's login and waits for the ticket it ends on. */
object BattleNetLoginGate {
    private val one = Mutex()

    @Volatile private var pending: CompletableDeferred<String?>? = null

    /** Signs the account in: its account page first, for the games list, then the ticket. */
    suspend fun signIn(context: Context): Result<Unit> {
        BattleNetAuth.clearWebSession()
        return ask(context, BattleNetAuth.ACCOUNT_CODE, account = true)
    }

    /** Makes sure [code] has a ticket of its own; asks only once per game. */
    suspend fun ensureTicket(context: Context, code: String): Result<Unit> {
        if (BattleNetAuth.account(context)?.tickets?.containsKey(code) == true) return Result.success(Unit)
        return ask(context, code, account = false)
    }

    private suspend fun ask(context: Context, code: String, account: Boolean): Result<Unit> = one.withLock {
        val answer = CompletableDeferred<String?>()
        pending = answer
        val intent = Intent(context, BattleNetOAuthActivity::class.java)
            .putExtra(BattleNetOAuthActivity.EXTRA_REGION, BattleNetAuth.account(context)?.region ?: BattleNetAuth.defaultRegion())
            .putExtra(BattleNetOAuthActivity.EXTRA_CODE, code)
            .putExtra(BattleNetOAuthActivity.EXTRA_ACCOUNT, account)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        val ticket = try {
            answer.await()
        } finally {
            pending = null
        }
        if (ticket == null) return@withLock Result.failure(IllegalStateException("Battle.net sign-in was not completed"))
        runCatching { BattleNetAuth.save(context, code, ticket) }
    }

    /** Called by the sign-in screen when it closes; null means it was dismissed. */
    fun deliver(ticket: String?) {
        pending?.complete(ticket)
    }
}
