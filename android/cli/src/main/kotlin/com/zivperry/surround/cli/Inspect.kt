package com.zivperry.surround.cli

import com.zivperry.surround.core.BandLevels
import com.zivperry.surround.core.Inspector
import com.zivperry.surround.core.IntegrityTracker
import com.zivperry.surround.core.Recording
import com.zivperry.surround.core.TapSync
import com.zivperry.surround.core.WavInfo
import com.zivperry.surround.core.long
import com.zivperry.surround.core.obj
import java.util.Locale

internal fun f(value: Double?, digits: Int): String =
    if (value == null || value.isNaN()) "–" else String.format(Locale.ROOT, "%.${digits}f", value)

/** Like [f], with a plus sign on what is not negative: for errors and differences. */
internal fun signed(value: Double?, digits: Int): String =
    if (value == null || value.isNaN()) "–" else String.format(Locale.ROOT, "%+.${digits}f", value)

internal fun row(label: String, value: Any?) = println("  ${label.padEnd(22)} ${value ?: "–"}")

private fun group(title: String, values: Map<String, Any?>) {
    println()
    println(title)
    for ((key, value) in values) {
        val text = when (value) {
            null -> "–"
            is List<*> -> if (value.isEmpty()) "none" else value.joinToString("; ")
            is String -> value.ifEmpty { "–" }
            else -> value.toString()
        }
        row(key.replace('_', ' '), text)
    }
}

private fun wav(info: WavInfo) =
    "${info.frames} frames, ${f(info.seconds, 2)} s, ${info.sampleRate} Hz, ${info.encoding.label}, ${info.channels} ch"

/**
 * Prints what a recording holds: the metadata, the integrity measures as the phone counted them
 * and as they come out of the stored samples, and the direct path period by period.
 * Returns 0 for a recording that is sound and not void.
 */
internal fun inspect(args: List<String>): Int {
    val target = args.firstOrNull { !it.startsWith("--") } ?: throw IllegalArgumentException("inspect needs a recording")
    val everyPeriod = "--all" in args
    val recording = Recording(Workspace.findRecording(target))
    val meta = recording.meta
    val stored = meta.integrity
    val signal = meta.signal

    println("Recording ${meta.id}")
    row("folder", recording.dir.path)
    row("started", "${meta.startedUtc}, ${f(meta.durationS, 2)} s")
    row("schema", meta.schema)
    group("Experiment", meta.experiment.toJson())
    group("Signal", meta.json.obj("signal"))
    group("Output", meta.json.obj("output"))
    group("Input", meta.json.obj("input"))
    group("Device and app", meta.json.obj("device"))
    group("Privacy filter", meta.json.obj("privacy_filter"))

    println()
    println("Integrity, as the phone counted")
    row("verdict", if (stored.isVoid) "VOID" else "good")
    for (reason in stored.voidReasons) row("void because", reason)
    for (warning in stored.warnings) row("note", warning)
    row("frames", "${stored.framesRecorded} recorded of ${stored.framesExpected} captured")
    row("warm-up", "${stored.warmupFrames} frames")
    row("periods", "${stored.periods}, of which ${stored.profiles} gave a profile")
    row("direct-path shifts", stored.shifts)
    row("direct-path drift", "${f(stored.driftMin, 3)} to ${f(stored.driftMax, 3)} samples")
    row("direct path", "${f(stored.directGainDb, 2)} dB at sample ${stored.directIndex}, " +
        "range ${f(stored.directGainMinDb, 2)} to ${f(stored.directGainMaxDb, 2)} dB")
    row("input peak", "${f(stored.inputPeakDbfs, 1)} dBFS")
    row("clipped samples", stored.clippedSamples)
    row("dropped blocks", stored.overflowBlocks)
    row("silenced blocks", stored.silentBlocks)
    row("underruns", stored.underruns)
    row("media volume", "${stored.volumeStart} at the start, ${stored.volumeMin} to ${stored.volumeMax} while recording")

    val report = Inspector.inspect(recording)
    val t = report.tracker
    println()
    println("Integrity, from the stored samples")
    row("rx.wav", wav(report.rx))
    row("tx.wav", report.tx?.let { wav(it) } ?: "missing")
    row("periods", "${t.blocks}, of which ${t.profiles} gave a profile")
    if (t.profiler != null) {
        row("direct-path shifts", t.shifts)
        row("direct-path drift", "${f(t.driftMin, 3)} to ${f(t.driftMax, 3)} samples")
        row("direct path", "${f(t.gainDb, 2)} dB at sample ${t.directIndex}, range ${f(t.gainMinDb, 2)} to ${f(t.gainMaxDb, 2)} dB")
    } else {
        row("direct path", "not checked: the signal has no matched filter")
    }
    row("input peak", "${f(20 * Math.log10(t.inputPeak), 1)} dBFS")
    row("clipped samples", t.clippedSamples)
    row("silent periods", t.silentBlocks)

    report.range?.let { range ->
        val phone = meta.range
        val here = range.summary()
        fun text(s: com.zivperry.surround.core.RangeSummary) =
            (s.distanceM?.let { "${f(it, 4)} m at ${f(s.levelDb, 1)} dB" } ?: "nothing within reach") +
                ", found in ${s.found} of ${s.pings} pings, noise ${f(s.noiseDb, 1)} dB"
        println()
        println("Range, estimator \"${com.zivperry.surround.core.RangeAnalyser.ESTIMATOR}\"")
        row("true distance", meta.experiment.trueDistanceM?.let { "${f(it, 3)} m" } ?: "not given")
        row("phone", phone?.let { text(it) } ?: "stored no analysis (recorded before schema 2)")
        row("computer", text(here))
        report.agreement?.let { a ->
            row(
                "phone against computer",
                if (a.identical) {
                    "identical to the last bit in ${a.pings} pings and in the mean profile"
                } else {
                    String.format(
                        Locale.ROOT, "largest difference %.5f mm, level %.5f dB, noise %.5f dB, mean profile %s dB; " +
                            "%d detections differ, %d pings unmatched%s",
                        a.distanceM * 1000, a.levelDb, a.noiseDb, f(a.profileDb, 5), a.detectionDiffers, a.unmatched,
                        if (meta.privacyFilter) " (the stored samples passed the privacy filter; the phone analysed them before it)" else "",
                    )
                },
            )
        }
    }

    println()
    println("Spectrum of rx.wav")
    row("level", "${f(report.bands.rmsDbfs, 1)} dBFS")
    row("below ${(BandLevels.BELOW_HZ / 1000)} kHz", "${f(report.bands.belowDb, 1)} dB of the total power")
    row("above ${(BandLevels.ABOVE_HZ / 1000)} kHz", "${f(report.bands.aboveDb, 1)} dB of the total power")

    println()
    println("Clocks")
    if (report.clock.valid) {
        row("audio timestamps", "${meta.captureTiming.size} pairs, capture at ${f(report.clock.rateHz, 2)} Hz, " +
            "largest deviation from a constant rate ${f(report.clock.maxResidualMs, 3)} ms")
    } else {
        row("audio timestamps", "none usable")
    }
    for (s in report.sensors) {
        row(s.name, "${s.events} events, ${f(s.rateHz, 1)} Hz, largest gap ${f(s.largestGapMs, 1)} ms")
    }
    if (report.clock.valid && report.sensors.isNotEmpty()) {
        val audioStart = report.clock.nanosAt(0.0)
        val audioEnd = report.clock.nanosAt(report.rx.frames.toDouble())
        val first = report.sensors.minOf { it.firstNs }
        val last = report.sensors.maxOf { it.lastNs }
        row("motion covers", "from ${f((first - audioStart) / 1e6, 0)} ms after the first audio frame " +
            "to ${f((last - audioEnd) / 1e6, 0)} ms after the last")
    }

    if (t.history.isNotEmpty()) {
        println()
        println("Direct path per period" + if (everyPeriod) "" else " (one row a second and every shift; --all prints every period)")
        println("  period  index   position  gain dB")
        for ((i, p) in t.history.withIndex()) {
            val show = everyPeriod || p.resynced && i > 0 || i % IntegrityTracker.WARMUP_PROFILES == 0 || i == t.history.size - 1
            if (!show) continue
            println(String.format(
                Locale.ROOT, "  %6d  %5d  %9.3f  %7.2f%s", p.period, p.directIndex, p.position, p.gainDb,
                if (p.resynced && i > 0) "  SHIFT" else "",
            ))
        }
    }

    println()
    if (report.problems.isEmpty()) {
        println("The files agree with the metadata.")
    } else {
        println("Problems")
        for (problem in report.problems) println("  $problem")
    }
    val sound = report.problems.isEmpty() && !stored.isVoid
    println(if (sound) "Verdict: good recording." else if (stored.isVoid) "Verdict: VOID." else "Verdict: not sound.")
    return if (sound) 0 else 1
}

/**
 * The clock check: finds one tap or vibration pulse in both the microphone signal and the
 * accelerometer and prints the time between the two.
 */
internal fun tap(args: List<String>): Int {
    val target = args.firstOrNull { !it.startsWith("--") } ?: throw IllegalArgumentException("tap needs a recording")
    val recording = Recording(Workspace.findRecording(target))
    val commanded = recording.meta.events.long("vibration_ns")
    val result = TapSync.find(recording, commanded)
    val audioS = result.audioNs / 1e9
    val motionS = result.motionNs / 1e9

    println("Clock check of ${recording.meta.id}")
    row("microphone", "event at frame ${result.audioFrame}, ${f(audioS, 4)} s on the boot-time clock, " +
        "${f(result.audioContrastDb, 0)} dB above the background")
    row("accelerometer", "event at ${f(motionS, 4)} s, ${f(result.motionContrastDb, 0)} dB above the background, " +
        "one sample every ${f(result.sensorIntervalMs, 2)} ms")
    if (commanded != null) {
        row("vibration commanded", "${f(commanded / 1e9, 4)} s: the microphone registers it " +
            "${f((result.audioNs - commanded) / 1e6, 1)} ms later, the accelerometer ${f((result.motionNs - commanded) / 1e6, 1)} ms later")
    }
    row("offset", "${f(result.offsetMs, 1)} ms (accelerometer minus microphone)")
    val clear = result.audioContrastDb >= 10 && result.motionContrastDb >= 10
    if (!clear) {
        println("No clear event was found in both signals; the offset above means nothing.")
        return 1
    }
    return 0
}
