package io.github.takeshinishikawa.comunicador.vision.device

import io.github.takeshinishikawa.comunicador.core.model.DeviceTier

/**
 * Ficha estática do aparelho (TK-038), lida pela `DeviceProbe` de cada plataforma. Sem identificador pessoal: só
 * fabricante/modelo comerciais e capacidades.
 *
 * @property socModel `null` antes da API 31 (Android) ou quando a plataforma não informa.
 * @property maxCpuFreqKhz maior frequência máxima entre os núcleos, ou `null` se ilegível.
 */
data class DeviceSpecs(
    val manufacturer: String,
    val model: String,
    val sdkInt: Int,
    val totalRamBytes: Long,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    val maxCpuFreqKhz: Long?,
    val socManufacturer: String?,
    val socModel: String?,
) {
    /** Faixa provisória só pela ficha; o benchmark (fps/p95 medidos) refina depois. */
    val provisionalTier: DeviceTier get() = provisionalTierOf(totalRamBytes, isLowRamDevice, cpuCores)

    companion object {
        private const val GIB: Long = 1L shl 30

        /**
         * Regra provisória (especificação, painel de aparelhos): Android Go/`isLowRamDevice` ou < 3,5 GiB → E0;
         * < 5 GiB → E1; < 7,5 GiB → M; senão T. Menos de 6 núcleos rebaixa um degrau (nunca abaixo de E0).
         * RAM informada pelo sistema fica abaixo da nominal (4 GB ≈ 3,6 GiB), daí os limiares.
         */
        fun provisionalTierOf(totalRamBytes: Long, isLowRamDevice: Boolean, cpuCores: Int): DeviceTier {
            if (isLowRamDevice || totalRamBytes < 7 * GIB / 2) return DeviceTier.E0
            val byRam = when {
                totalRamBytes < 5 * GIB -> DeviceTier.E1
                totalRamBytes < 15 * GIB / 2 -> DeviceTier.M
                else -> DeviceTier.T
            }
            return if (cpuCores in 1..5) DeviceTier.entries[maxOf(0, byRam.ordinal - 1)] else byRam
        }
    }
}
