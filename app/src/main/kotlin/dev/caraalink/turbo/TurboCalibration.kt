package dev.caraalink.turbo

/**
 * Turbo calibration: tries a few mirror bitrate x frame-rate pairs on the live car link,
 * measures each with [dev.caraalink.diagnostics.PerfStats], and keeps the pair with the
 * least lag. Only the mirror leg (phone -> car) is tuned here; Android Auto's own frame
 * rate needs a full reconnect, so it stays on whatever Turbo asked for.
 */
object TurboCalibration {
    /** Set by CarSession while the car shows a picture; null when there's nothing to calibrate. */
    @Volatile
    var runner: ((onProgress: (String) -> Unit) -> Unit)? = null

    data class Candidate(val bitrateKbps: Int, val fps: Int)

    data class Result(
        val candidate: Candidate,
        val fps: Float,
        val encodeMs: Float,
        val linkMs: Float,
        val dropped: Long,
    ) {
        /** Lower is better: lag in ms, plus penalties for drops and for missing the target frame rate. */
        val score: Float
            get() = linkMs.coerceAtLeast(0f) + encodeMs.coerceAtLeast(0f) +
                dropped * 20f + (candidate.fps - fps).coerceAtLeast(0f) * 4f

        fun label() = "${candidate.bitrateKbps} kbps · ${candidate.fps} fps → " +
            "${fps.toInt()} fps, lag ${(linkMs.coerceAtLeast(0f) + encodeMs.coerceAtLeast(0f)).toInt()} ms, perdidos $dropped"
    }

    const val WARMUP_MS = 3_000L
    const val MEASURE_MS = 7_000L

    /** A pushing car gets 30 and 60 fps tried; a pulling car sets its own pace, so only bitrate varies. */
    fun candidates(pushMode: Boolean, carKbps: Int): List<Candidate> {
        val rates = listOf(carKbps.coerceIn(1_000, 12_000), 6_000, 4_000, 2_500).distinct()
        val fpsList = if (pushMode) listOf(60, 30) else listOf(30)
        return fpsList.flatMap { f -> rates.map { Candidate(it, f) } }
    }

    /** Best score wins; within 3 ms of it, the higher bitrate (sharper picture) wins. */
    fun pickBest(results: List<Result>): Result? {
        val min = results.minOfOrNull { it.score } ?: return null
        return results.filter { it.score <= min + 3f }
            .maxWithOrNull(compareBy<Result>({ it.candidate.bitrateKbps }, { it.candidate.fps }))
    }
}
