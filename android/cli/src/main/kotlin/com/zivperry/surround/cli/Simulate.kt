package com.zivperry.surround.cli

import com.zivperry.surround.core.Arrival
import com.zivperry.surround.core.ExperimentInfo
import com.zivperry.surround.core.RecordingFiles
import com.zivperry.surround.core.SignalSpec
import com.zivperry.surround.core.Simulator
import com.zivperry.surround.core.Synthetic
import java.io.File

/**
 * `simulate`: writes a synthetic recording of a wall at a known distance, or of open space, into
 * a folder of the caller's choice. The tools can then be tried without a phone and without the
 * recorded data. Simulations are kept apart from `data/recordings/`, which holds measurements only.
 */
internal fun simulate(raw: List<String>): Int {
    val args = Args(raw, valued = setOf("--distance", "--seconds", "--experiment", "--seed"), switches = setOf("--filtered"))
    val parent = File(args.positional.firstOrNull() ?: throw IllegalArgumentException("simulate needs a folder to write into"))
    require(parent.absoluteFile != Workspace.recordings.absoluteFile) {
        "${Workspace.shown(Workspace.recordings)} holds measurements only; write simulations somewhere else"
    }
    val spec = SignalSpec.PROTOTYPE
    val sampleRate = 48_000
    val seconds = args.number("--seconds") ?: 5.0
    val periods = Math.ceil(seconds * sampleRate / spec.periodSamples).toInt()
    val delay = args.number("--distance")?.let { Simulator.delayFor(it, sampleRate) }
    val truth = delay?.let { Simulator.rangeOf(it, sampleRate) }
    require(truth == null || truth > 0) { "--distance is the wall's range in metres" }
    val experiment = ExperimentInfo(
        id = args.value("--experiment") ?: "SIM",
        site = "simulation",
        target = if (truth == null) "open space" else "wall under the calibrated law",
        trueDistanceM = truth,
        distanceMethod = "by construction",
        walking = args.has("--filtered"),
        note = "synthetic recording, not a measurement",
    )
    val now = System.currentTimeMillis()
    val dir = File(parent, RecordingFiles.folderName(now, experiment.id))
    val recording = Simulator.write(
        dir = dir,
        experiment = experiment,
        echoes = if (delay == null) emptyList() else listOf(Arrival(delay, Synthetic.wallGain(truth!!))),
        periods = periods,
        startedEpochMs = now,
        seed = args.number("--seed")?.toLong() ?: 1,
    )
    println("  wrote    ${Workspace.shown(recording.dir)}")
    println("  holds    " + (truth?.let { "a wall at ${f(it, 4)} m" } ?: "open space") + ", $periods ping periods")
    return 0
}
