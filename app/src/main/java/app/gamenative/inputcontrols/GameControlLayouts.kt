package app.gamenative.inputcontrols

import android.content.Context
import app.gamenative.data.ShooterModeConfig
import com.winlator.container.Container
import com.winlator.inputcontrols.InputControlsManager
import java.util.Locale
import timber.log.Timber

/** Ready-made control layouts that load the first time a matching game is opened. */
object GameControlLayouts {
    private const val OFFERED_EXTRA = "gameControlsOffered"

    /** Normalised game title to bundled profile name. Remastered editions use different keys. */
    private val LAYOUTS = mapOf(
        "bioshock" to "BioShock (2007)",
        "bioshock classic" to "BioShock (2007)",
    )

    fun profileNameFor(gameTitle: String): String? = LAYOUTS[normalize(gameTitle)]

    /** Applies the layout once, and only to a game whose controls were never changed. */
    fun applyOnFirstLaunch(context: Context, container: Container, gameTitle: () -> String): Boolean {
        if (!isUntouched(container)) return false
        return runCatching {
            val profileName = profileNameFor(gameTitle()) ?: return false
            val manager = InputControlsManager(context)
            val profile = manager.getProfiles(false).firstOrNull { it.name == profileName } ?: return false
            container.putExtra(OFFERED_EXTRA, "1")
            ControlProfileService.applyProfile(context, container, manager, profile)
            true
        }.onFailure { Timber.w(it, "Unable to load the control layout for this game") }.getOrDefault(false)
    }

    private fun isUntouched(container: Container): Boolean =
        container.getExtra(OFFERED_EXTRA).isEmpty() &&
            (container.getExtra("profileId", "0").toIntOrNull() ?: 0) == 0 &&
            !container.isTouchscreenMode &&
            container.isShooterMode &&
            ShooterModeConfig.fromJson(container.shooterConfig) == ShooterModeConfig()

    private fun normalize(title: String): String =
        title.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
}
