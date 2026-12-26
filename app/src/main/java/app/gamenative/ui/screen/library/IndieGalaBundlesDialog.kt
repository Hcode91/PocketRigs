package app.gamenative.ui.screen.library

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.data.GameSource
import app.gamenative.service.SteamService
import app.gamenative.service.indiegala.IndieGalaBundle
import app.gamenative.service.indiegala.IndieGalaBundleItem
import app.gamenative.service.indiegala.IndieGalaBundles
import app.gamenative.service.store.StoreGames
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.util.SnackbarManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class OpenBundle(val items: List<IndieGalaBundleItem> = emptyList(), val inSteam: Set<Int> = emptySet(), val problem: String? = null)

/**
 * The account's IndieGala bundles. Steam keys are handed to Steam's own page, where the user
 * confirms them; downloads are installed into the IndieGala tab.
 */
@Composable
fun IndieGalaBundlesDialog(onOpenSite: () -> Unit, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bundles by remember { mutableStateOf<List<IndieGalaBundle>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val open = remember { mutableStateMapOf<String, OpenBundle>() }

    LaunchedEffect(attempt) {
        problem = null
        bundles = null
        try {
            bundles = IndieGalaBundles.list(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.message ?: "Your bundles couldn't be read"
        }
    }

    fun load(bundle: IndieGalaBundle) {
        open.remove(bundle.id)
        scope.launch {
            open[bundle.id] = try {
                val items = IndieGalaBundles.contents(context, bundle.id)
                val inSteam = withContext(Dispatchers.IO) {
                    items.mapNotNull { it.steamAppId }.filterTo(HashSet()) { id ->
                        SteamService.getAppInfoOf(id)?.let { it.packageId != SteamService.INVALID_PKG_ID } == true
                    }
                }
                if (items.any { it.downloadUrl.isNotEmpty() }) StoreGames.refreshLibrary(context, GameSource.INDIEGALA)
                OpenBundle(items, inSteam)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OpenBundle(problem = e.message ?: "This bundle couldn't be read")
            }
        }
    }

    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismissRequest) { Icon(Icons.Default.Close, contentDescription = "Close") }
                    Text("IndieGala bundles", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    RingTextButton(onClick = onOpenSite) { Text("Open IndieGala") }
                }
                val list = bundles
                when {
                    problem != null -> Problem(problem.orEmpty()) { attempt++ }
                    list == null -> Loading("Reading your bundles…")
                    list.isEmpty() -> Text("There are no bundles on this account.", Modifier.padding(24.dp))
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(list, key = { it.id }) { bundle ->
                            val isOpen = expanded == bundle.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expanded = if (isOpen) null else bundle.id
                                        if (!isOpen && open[bundle.id] == null) load(bundle)
                                    }
                                    .padding(horizontal = 20.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(bundle.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Icon(if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                            }
                            if (isOpen) {
                                val content = open[bundle.id]
                                when {
                                    content == null -> Loading("Reading this bundle…")
                                    content.problem != null -> Problem(content.problem) { load(bundle) }
                                    else -> content.items.forEach { BundleItem(it, it.steamAppId in content.inSteam, onOpenSite) }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Loading(text: String) {
    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(text)
    }
}

@Composable
private fun Problem(text: String, onRetry: () -> Unit) {
    Column(Modifier.padding(24.dp)) {
        Text(text)
        RingTextButton(onClick = onRetry) { Text("Try again") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BundleItem(item: IndieGalaBundleItem, inSteam: Boolean, onOpenSite: () -> Unit) {
    val context = LocalContext.current
    val games by StoreGames.all.collectAsState()
    Column(Modifier.fillMaxWidth().padding(start = 32.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)) {
        Text(item.name)
        if (inSteam) {
            Text("Already in your Steam library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (item.steamKey.isNotEmpty()) {
                if (!inSteam) RingTextButton(onClick = { redeemOnSteam(context, item) }) { Text("Redeem on Steam") }
                RingTextButton(onClick = { copyKey(context, item) }) { Text("Copy key") }
            }
            if (item.downloadUrl.isNotEmpty()) {
                val game = games.firstOrNull { it.source == GameSource.INDIEGALA.name && it.productId == item.productId }
                if (game?.isInstalled == true) {
                    Text("Installed", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                } else {
                    RingTextButton(
                        enabled = game != null,
                        onClick = {
                            game?.let { StoreGames.download(context, it.appId) }
                                ?.onSuccess { SnackbarManager.show("Downloading ${item.name}. It's in the IndieGala tab") }
                                ?.onFailure { SnackbarManager.show("Couldn't start ${item.name}: ${it.message ?: "unknown error"}") }
                        },
                    ) { Text("Install") }
                }
            }
            // A key that hasn't been revealed yet, or something this screen doesn't know.
            if (item.steamKey.isEmpty() && item.downloadUrl.isEmpty()) {
                RingTextButton(onClick = onOpenSite) { Text(if (item.isSteam) "Get key on IndieGala" else "Open on IndieGala") }
            }
        }
    }
}

/** Steam's own page, with the key filled in and nothing sent until the user agrees there. */
private fun redeemOnSteam(context: Context, item: IndieGalaBundleItem) {
    val page = Uri.parse("https://store.steampowered.com/account/registerkey").buildUpon().appendQueryParameter("key", item.steamKey).build()
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { SnackbarManager.show("There is no browser to open Steam's page in") }
}

private fun copyKey(context: Context, item: IndieGalaBundleItem) {
    val clip = ClipData.newPlainText("Steam key", item.steamKey)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    SnackbarManager.show("Copied the key for ${item.name}")
}
