package io.github.takeshinishikawa.comunicador

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A vigia num Android simulado. Que o sistema a mostra quando o outro processo morre foi provado no emulador (ver o PR) e é do aparelho. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuardActivityTest {
    private val application = RuntimeEnvironment.getApplication()

    @BeforeTest
    fun freshCount() {
        File(application.noBackupFilesDir, "vigia").delete()
    }

    private fun screen(saved: Bundle? = null, intent: Intent? = null) =
        Robolectric.buildActivity(GuardActivity::class.java, intent).create(saved).start()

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
    fun theCountSurvivesTheEndOfItsProcessWithNothingSaved() {
        repeat(6) { assertEquals(MainActivity::class.java.name, screen().fall(), "abertura $it") }
        assertNull(screen().fall())
        assertEquals(false, File(application.noBackupFilesDir, "falhas").exists(), "o arquivo da principal é só dela")
    }

    /** A vigia abre, morre, e a principal a refaz: uma queda conta uma vez, e continuam valendo cinco. */
    @Test
    fun aGuardPutBackDoesNotCountTheSameFallTwice() {
        repeat(6) {
            assertEquals(MainActivity::class.java.name, screen().fall(), "abertura $it")
            assertEquals(MainActivity::class.java.name, screen(intent = GuardActivity.restore(application, counted = true, pinned = false)).fall(), "refeita $it")
        }
        val last = screen(intent = GuardActivity.restore(application, counted = true, pinned = false))
        assertEquals(MainActivity::class.java.name, last.fall())
        assertNull(last.fall(), "só a primeira abertura da refeita já estava na conta")
    }

    /** O Android trouxe a principal de volta sem passar pela vigia: a queda entra na conta ao refazê-la, senão o ciclo não teria fim. */
    @Test
    fun aGuardPutBackCountsTheFallNobodyCounted() {
        repeat(6) { assertEquals(MainActivity::class.java.name, screen(intent = GuardActivity.restore(application, counted = false, pinned = false)).fall(), "$it") }
        assertNull(screen(intent = GuardActivity.restore(application, counted = false, pinned = false)).fall())
    }
}
