package io.github.takeshinishikawa.comunicador

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** O sensor de luz num Android simulado: ligado só enquanto alguém coleta. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidLightTest {
    private val context = RuntimeEnvironment.getApplication()
    private val sensors = shadowOf(context.getSystemService(SensorManager::class.java))

    @Test
    fun theSensorIsOnOnlyWhileSomeoneCollects() = runTest(UnconfinedTestDispatcher()) {
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_LIGHT))
        val light = AndroidLight(context)
        assertEquals(0, sensors.getListeners().size)
        val seen = mutableListOf<Float>()
        val collecting = launch { light.lux.collect { seen += it } }
        assertEquals(1, sensors.getListeners().size)
        val event = ReflectionHelpers.callConstructor(SensorEvent::class.java, ClassParameter.from(Int::class.javaPrimitiveType, 1))
        event.values[0] = 42f
        sensors.sendSensorEventToListeners(event)
        assertEquals(listOf(42f), seen)
        collecting.cancel()
        collecting.join()
        assertEquals(0, sensors.getListeners().size)
    }

    @Test
    fun withoutTheSensorOrRefusedTheFlowJustEnds() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<Float>()
        AndroidLight(context).lux.collect { seen += it } // não fica preso
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_LIGHT))
        sensors.setForceListenersToFail(true)
        AndroidLight(context).lux.collect { seen += it }
        assertTrue(seen.isEmpty())
        assertEquals(0, sensors.getListeners().size)
    }
}
