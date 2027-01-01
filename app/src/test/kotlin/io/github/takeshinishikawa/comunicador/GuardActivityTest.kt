package io.github.takeshinishikawa.comunicador

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A vigia num Android simulado. Que o sistema a mostra quando o outro processo morre foi provado no emulador (ver o PR) e é do aparelho. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuardActivityTest {
    private fun screen(saved: Bundle? = null) = Robolectric.buildActivity(GuardActivity::class.java).create(saved).start()

    /** O app caiu e a vigia ficou à vista. @return a tela que ela abriu. */
    private fun ActivityController<GuardActivity>.fall(): String? {
        resume()
        val opened = shadowOf(get()).nextStartedActivity?.component?.className
        pause()
        return opened
    }

    private fun ActivityController<GuardActivity>.message(): TextView? =
        get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as? TextView

    @Test
    fun opensTheAppAndReopensItFiveTimesThenWaitsForATouch() {
        val guard = screen()
        repeat(6) { assertEquals(MainActivity::class.java.name, guard.fall(), "abertura $it") }
        assertNull(guard.message())
        assertNull(guard.fall())
        assertEquals(GuardActivity.STOPPED, guard.message()?.text)
        assertEquals(View.VISIBLE, guard.message()?.visibility)
        // A tela apaga e acende muito depois: continua à espera de alguém.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(20))
        assertNull(guard.fall())
        assertNotNull(guard.message()).performClick()
        assertEquals(MainActivity::class.java.name, shadowOf(guard.get()).nextStartedActivity?.component?.className)
        repeat(5) { assertEquals(MainActivity::class.java.name, guard.fall(), "depois do toque, $it") }
        assertNull(guard.fall(), "o toque zera a conta, mas não solta o freio para sempre")
    }

    @Test
    fun theCountSurvivesTheGuardBeingRecreated() {
        val state = Bundle()
        val guard = screen()
        repeat(6) { guard.fall() }
        guard.saveInstanceState(state)
        assertNull(screen(state).fall())
        assertEquals(MainActivity::class.java.name, screen().fall())
    }
}
