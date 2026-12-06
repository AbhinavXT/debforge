package com.abhinavxt.debforge.player

import android.media.audiofx.DynamicsProcessing

/**
 * Night mode (even out volume) and voice boost, one effect: evens out loud and quiet. A compressor brings explosions and
 * music down, make-up gain lifts dialogue, and a limiter catches peaks, so
 * the volume can stay low without missing what people say. Android's
 * DynamicsProcessing effect on the player's audio session (API 28+).
 */
class NightMode private constructor(private val effect: DynamicsProcessing) {

    fun release() = runCatching { effect.release() }

    companion object {
        /** Settings for every channel; surround downmixes and stereo alike. */
        private const val CHANNELS = 8

        /**
         * Voice boost curve as (upper edge in Hz, gain in dB) per band: a mild cut below 150 Hz, a lift from
         * about 1 to 4 kHz, flat above. It is a separate effect from the equalizer, so it stacks on top of it.
         */
        internal val VOICE_BANDS = listOf(
            150f to -3f, 400f to 0f, 1_000f to 1.5f, 2_000f to 4f, 4_000f to 3f, 20_000f to 0f
        )

        /** Null if the device has no DynamicsProcessing for this session. */
        fun attach(sessionId: Int, evenOut: Boolean = true, voiceBoost: Boolean = false): NightMode? = runCatching {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                CHANNELS,
                /* preEqInUse = */ voiceBoost, if (voiceBoost) VOICE_BANDS.size else 0,
                /* mbcInUse = */ evenOut, if (evenOut) 1 else 0,
                /* postEqInUse = */ false, 0,
                /* limiterInUse = */ true
            ).build()
            val band = DynamicsProcessing.MbcBand(
                /* enabled = */ true,
                /* cutoffFrequency = */ 20_000f,
                /* attackTime ms = */ 3f,
                /* releaseTime ms = */ 120f,
                /* ratio = */ 4f,
                /* threshold dB = */ -30f,
                /* kneeWidth dB = */ 10f,
                /* noiseGateThreshold dB = */ -90f,
                /* expanderRatio = */ 1f,
                /* preGain dB = */ 0f,
                /* postGain dB = */ 9f
            )
            if (evenOut) config.setMbcAllChannelsTo(DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, band) })
            if (voiceBoost) {
                val eq = DynamicsProcessing.Eq(true, true, VOICE_BANDS.size).apply {
                    VOICE_BANDS.forEachIndexed { i, (hz, db) -> setBand(i, DynamicsProcessing.EqBand(true, hz, db)) }
                }
                config.setPreEqAllChannelsTo(eq)
            }
            config.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(
                    /* inUse = */ true, /* enabled = */ true, /* linkGroup = */ 0,
                    /* attackTime ms = */ 1f, /* releaseTime ms = */ 60f,
                    /* ratio = */ 10f, /* threshold dB = */ -2f, /* postGain dB = */ 0f
                )
            )
            NightMode(DynamicsProcessing(0, sessionId, config).apply { enabled = true })
        }.getOrNull()
    }
}
