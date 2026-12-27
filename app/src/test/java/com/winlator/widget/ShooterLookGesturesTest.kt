package com.winlator.widget

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.ShooterModeConfig
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.xserver.Pointer
import com.winlator.xserver.XServer
import java.time.Duration
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.kotlin.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ShooterLookGesturesTest {
    private val xServer = mock<XServer>()
    private lateinit var view: InputControlsView
    private val fingers = linkedMapOf<Int, Pair<Float, Float>>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        view = InputControlsView(context)
        // Timed releases only run while the view is in a window.
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        pass(50)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 2000, 900)
        view.setXServer(xServer)
        view.setProfile(ControlsProfile(context, 1))
        configure(
            ShooterModeConfig(
                movementType = ShooterModeConfig.MOVEMENT_WASD,
                lookType = ShooterModeConfig.LOOK_MOUSE,
                lookTapBinding = "MOUSE_LEFT_BUTTON",
                lookTwoFingerTapBinding = "MOUSE_RIGHT_BUTTON",
                lookSwipeUpBinding = "MOUSE_SCROLL_UP",
                lookSwipeDownBinding = "MOUSE_SCROLL_DOWN",
            ),
        )
        view.setContainerShooterMode(true)
    }

    private fun configure(config: ShooterModeConfig) = view.setShooterModeConfig(ShooterModeConfig.fromJson(config.toJson()))

    private fun send(action: Int, id: Int) {
        val ids = fingers.keys.toList()
        val index = ids.indexOf(id)
        val masked = if (ids.size > 1 && action == MotionEvent.ACTION_DOWN) MotionEvent.ACTION_POINTER_DOWN
        else if (ids.size > 1 && action == MotionEvent.ACTION_UP) MotionEvent.ACTION_POINTER_UP else action
        val props = ids.map { MotionEvent.PointerProperties().apply { this.id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
        val coords = ids.map { MotionEvent.PointerCoords().apply { x = fingers[it]!!.first; y = fingers[it]!!.second } }.toTypedArray()
        val now = SystemClock.uptimeMillis()
        val coded = if (masked == MotionEvent.ACTION_MOVE) masked else masked or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val event = MotionEvent.obtain(now, now, coded, ids.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        view.onTouchEvent(event)
        event.recycle()
    }

    private fun down(id: Int, x: Float, y: Float) { fingers[id] = x to y; send(MotionEvent.ACTION_DOWN, id) }
    private fun move(id: Int, x: Float, y: Float) { fingers[id] = x to y; send(MotionEvent.ACTION_MOVE, id) }
    private fun up(id: Int) { send(MotionEvent.ACTION_UP, id); fingers.remove(id) }
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun presses(button: Pointer.Button, count: Int) {
        verify(xServer, times(count)).injectPointerButtonPress(button)
        verify(xServer, times(count)).injectPointerButtonRelease(button)
    }

    @Test
    fun `tap on the look side clicks and releases`() {
        down(0, 1500f, 400f); pass(60); up(0); pass(200)
        presses(Pointer.Button.BUTTON_LEFT, 1)
    }

    @Test
    fun `drag looks around without firing`() {
        down(0, 1500f, 400f); move(0, 1600f, 420f); up(0); pass(200)
        presses(Pointer.Button.BUTTON_LEFT, 0)
        verify(xServer, atLeastOnce()).injectPointerMoveDelta(anyInt(), anyInt())
    }

    @Test
    fun `resting a finger does not fire`() {
        down(0, 1500f, 400f); pass(600); up(0); pass(200)
        presses(Pointer.Button.BUTTON_LEFT, 0)
    }

    @Test
    fun `tap on the movement side never fires`() {
        down(0, 300f, 600f); pass(40); up(0); pass(200)
        presses(Pointer.Button.BUTTON_LEFT, 0)
    }

    @Test
    fun `two finger tap swaps once and does not fire`() {
        down(0, 1400f, 400f); pass(20); down(1, 1600f, 400f); pass(50); up(1); pass(10); up(0); pass(200)
        presses(Pointer.Button.BUTTON_RIGHT, 1)
        presses(Pointer.Button.BUTTON_LEFT, 0)
    }

    @Test
    fun `two finger tap works in either lift order while walking`() {
        down(5, 300f, 600f); move(5, 300f, 450f)
        down(0, 1400f, 400f); down(1, 1600f, 400f); pass(50); up(0); up(1); pass(200)
        presses(Pointer.Button.BUTTON_RIGHT, 1)
        presses(Pointer.Button.BUTTON_LEFT, 0)
    }

    @Test
    fun `two finger swipes scroll and keep the camera still`() {
        down(0, 1400f, 400f); down(1, 1600f, 400f)
        move(0, 1400f, 350f); move(1, 1600f, 350f)
        up(1); up(0); pass(200)
        presses(Pointer.Button.BUTTON_SCROLL_UP, 1)

        down(0, 1400f, 400f); down(1, 1600f, 400f)
        move(0, 1400f, 450f); move(1, 1600f, 450f)
        up(0); up(1); pass(200)
        presses(Pointer.Button.BUTTON_SCROLL_DOWN, 1)
        presses(Pointer.Button.BUTTON_RIGHT, 0)
        presses(Pointer.Button.BUTTON_LEFT, 0)
        verify(xServer, never()).injectPointerMoveDelta(anyInt(), anyInt())
    }

    @Test
    fun `gestures stay off unless a layout sets them`() {
        configure(ShooterModeConfig(lookType = ShooterModeConfig.LOOK_MOUSE))
        down(0, 1500f, 400f); pass(60); up(0); pass(200)
        Pointer.Button.values().forEach { presses(it, 0) }
    }
}
