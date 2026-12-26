package app.gamenative.service.indiegala

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.gamenative.ui.screen.auth.IndieGalaLoginActivity
import kotlinx.coroutines.CompletableDeferred

/** Opens IndieGala's login page and waits until it has signed someone in. */
object IndieGalaLoginGate {
    @Volatile private var pending: CompletableDeferred<IndieGalaApi.Account?>? = null

    suspend fun signIn(context: Context): Result<Unit> {
        val answer = CompletableDeferred<IndieGalaApi.Account?>()
        pending?.complete(null)
        pending = answer
        IndieGalaApi.clearWebSession()
        val intent = Intent(context, IndieGalaLoginActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        val account = answer.await() ?: return Result.failure(IllegalStateException("IndieGala sign-in was not completed"))
        return runCatching { IndieGalaApi.save(context, account) }
    }

    /** Called by the sign-in screen when it closes; null means it was dismissed. */
    fun deliver(account: IndieGalaApi.Account?) {
        pending?.complete(account)
        pending = null
    }
}
