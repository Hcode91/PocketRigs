package app.gamenative.inputcontrols

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.ShooterModeConfig
import com.winlator.PrefManager
import com.winlator.container.Container
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.InputControlsManager
import com.winlator.widget.InputControlsView
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GameControlLayoutsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = Files.createTempDirectory("game-layout").toFile()
    private val game = Container("GOG_1").apply { rootDir = root }

    @Before
    fun clean() { InputControlsManager.getProfilesDir(context).listFiles()?.forEach { it.delete() } }

    @After
    fun tearDown() { root.deleteRecursively(); clean() }

    private fun launch(title: String = "BioShock™") = GameControlLayouts.applyOnFirstLaunch(context, game) { title }

    @Test
    fun onlyTheOriginalGameMatches() {
        listOf("BioShock", "BioShock™", "BioShock™ Classic", "bioshock").forEach { assertNotNull(it, GameControlLayouts.profileNameFor(it)) }
        listOf("BioShock™ Remastered", "BioShock 2", "BioShock Infinite", "", "Unknown").forEach { assertNull(it, GameControlLayouts.profileNameFor(it)) }
    }

    @Test
    fun firstLaunchLoadsTheLayoutOnceAndKeepsItAcrossRestarts() {
        assertTrue(launch())
        val id = game.getExtra("profileId", "0").toInt()
        assertNotEquals(0, id)
        val config = ShooterModeConfig.fromJson(game.shooterConfig)
        assertEquals("wasd", config.movementType)
        assertEquals("mouse", config.lookType)
        assertEquals("MOUSE_LEFT_BUTTON", config.lookTapBinding)
        assertFalse(launch())
        // Going back to the default afterwards is respected.
        game.putExtra("profileId", "0")
        game.shooterConfig = ""
        assertFalse(launch())
    }

    @Test
    fun changedControlsAreLeftAlone() {
        game.putExtra("profileId", "7"); assertFalse(launch()); game.putExtra("profileId", "0")
        game.setShooterConfig(ShooterModeConfig(lookSensitivityX = 2f).toJson()); assertFalse(launch()); game.setShooterConfig("")
        game.isTouchscreenMode = true; assertFalse(launch()); game.isTouchscreenMode = false
        assertFalse(launch("Half-Life"))
        assertTrue(launch())
    }

    @Test
    fun phonesWithTheOldBuildGetTheNewLayout() {
        InputControlsManager(context).profiles
        val dir = InputControlsManager.getProfilesDir(context)
        // An older build: same version code, no BioShock layout, and its number taken by the user's own layout.
        val mine = JSONObject(File(dir, "controls-6.icp").readText()).put("name", "My layout").put("listed", true).toString()
        File(dir, "controls-6.icp").writeText(mine)
        PrefManager.init(context)
        PrefManager.putString("inputcontrols_app_version", com.winlator.core.AppUtils.getVersionCode(context).toString()).get()
        val names = InputControlsManager(context).profiles.map { it.name }
        assertTrue(names.toString(), "BioShock (2007)" in names)
        assertTrue(names.toString(), "My layout" in names)
        assertEquals(mine, File(dir, "controls-6.icp").readText())
        assertEquals(1, InputControlsManager(context).profiles.count { it.name == "BioShock (2007)" })
        assertTrue(launch())
    }

    @Test
    fun buttonsFitWithoutOverlapping() {
        assertTrue(launch())
        val profile = InputControlsManager(context).getProfile(game.getExtra("profileId").toInt())!!
        val raw = context.assets.open("inputcontrols/profiles/controls-6.icp").bufferedReader().use { JSONObject(it.readText()) }
        for ((width, height) in listOf(3120 to 1440, 2340 to 1080, 1920 to 1080)) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val view = InputControlsView(context)
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            view.setContainerShooterMode(true)
            view.setShooterModeConfigJson(game.shooterConfig)
            profile.loadElements(view)
            view.setProfile(profile)
            view.setShowTouchscreenControls(true)
            view.setOverlayOpacity(0.8f)
            val canvas = Canvas(bitmap).apply { drawColor(Color.rgb(24, 38, 44)) }
            view.draw(canvas)
            File("build/bioshock-$width.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val elements = profile.elements
            assertEquals(raw.getJSONArray("elements").length(), elements.size)
            val unit = width / 100f
            val toggle = android.graphics.Rect((width / 2f - unit * 6).toInt(), 0, (width / 2f + unit * 6).toInt(), (unit * 4.5f).toInt())
            elements.forEachIndexed { i, a ->
                assertNotEquals(a.text, Binding.NONE, a.getBindingAt(0))
                val box = a.boundingBox
                assertTrue("${a.text} $box on $width", box.left >= 0 && box.top >= 0 && box.right <= width && box.bottom <= height)
                assertFalse("${a.text} covers the mouse toggle", android.graphics.Rect.intersects(box, toggle))
                elements.drop(i + 1).forEach { b ->
                    assertFalse("${a.text} overlaps ${b.text} on $width", android.graphics.Rect.intersects(box, b.boundingBox))
                }
            }
        }
    }
}
