package io.github.takeshinishikawa.comunicador

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import io.github.takeshinishikawa.comunicador.wiring.LightPort
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * O sensor de luz da frente do celular. Não pede permissão. Registrado só enquanto alguém coleta; sem sensor, ou recusado pelo Android, o
 * fluxo acaba sem mandar nada. Mede a luz que chega ao celular, não ao rosto: janela atrás da pessoa passa.
 */
class AndroidLight(private val context: Context) : LightPort {
    override val lux: Flow<Float> = callbackFlow {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_LIGHT)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                event.values.firstOrNull()?.let { trySend(it) }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        if (sensor == null || !sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
            close()
        }
        awaitClose { sensors?.unregisterListener(listener) }
    }.conflate()
}
