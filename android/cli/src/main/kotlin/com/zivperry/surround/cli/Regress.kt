package com.zivperry.surround.cli

import com.zivperry.surround.core.Agreement
import com.zivperry.surround.core.Json
import com.zivperry.surround.core.RangeAnalyser
import com.zivperry.surround.core.Ranging
import com.zivperry.surround.core.Recording
import com.zivperry.surround.core.RecordingFiles
import com.zivperry.surround.core.Simulator
import com.zivperry.surround.core.int
import com.zivperry.surround.core.list
import com.zivperry.surround.core.num
import com.zivperry.surround.core.obj
import com.zivperry.surround.core.str
import java.io.File
import java.security.MessageDigest

private const val MANIFEST_SCHEMA = 1
private const val DEFAULT_TOLERANCE_M = 0.02

private const val ABOUT =
    "The regression set: recordings with known answers. `surround regress` runs the range estimators over " +
        "them and prints a pass/fail table. The recordings themselves are in data/recordings/, outside git; " +
        "rx_sha256 shows whether a copy is the recording that was listed. `reference` is what the estimator " +
        "gave when the entry was added, and it must not change."

/**
 * One line of the regression set.
 *
 * @param trueDistanceM the ground truth, or null for an entry that only guards against change.
 * @param referenceM the distance the estimator gave when the entry was added; null means "nothing found".
 */
private class Entry(
    val recording: String,
    val sha256: String,
    val trueDistanceM: Double?,
    val toleranceM: Double,
    val referenceM: Double?,
    val referenceFound: Int,
    val referencePings: Int,
) {
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "recording" to recording,
        "rx_sha256" to sha256,
        "true_distance_m" to trueDistanceM,
        "tolerance_m" to toleranceM,
        "reference" to linkedMapOf(
            "estimator" to RangeAnalyser.ESTIMATOR,
            "distance_m" to referenceM,
            "found" to referenceFound,
            "pings" to referencePings,
        ),
    )

    companion object {
        fun fromJson(j: Map<String, Any?>) = Entry(
            recording = j.str("recording") ?: throw IllegalArgumentException("a manifest entry names no recording"),
            sha256 = j.str("rx_sha256") ?: "",
            trueDistanceM = j.num("true_distance_m"),
            toleranceM = j.num("tolerance_m") ?: DEFAULT_TOLERANCE_M,
            referenceM = j.obj("reference").num("distance_m"),
            referenceFound = j.obj("reference").int("found") ?: 0,
            referencePings = j.obj("reference").int("pings") ?: 0,
        )
    }
}

private fun readManifest(): List<Entry> {
    val file = Workspace.manifest
    if (!file.isFile) return emptyList()
    val json = Json.parseObject(file.readText())
    require((json.int("schema") ?: 0) <= MANIFEST_SCHEMA) { "${file.path} is of a newer schema than this tool reads" }
    return json.list("entries").map { @Suppress("UNCHECKED_CAST") Entry.fromJson(it as Map<String, Any?>) }
}

private fun writeManifest(entries: List<Entry>) {
    val json = linkedMapOf("schema" to MANIFEST_SCHEMA, "about" to ABOUT, "entries" to entries.map { it.toJson() })
    Workspace.manifest.parentFile.mkdirs()
    Workspace.manifest.writeText(Json.write(json) + "\n")
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { String.format("%02x", it) }
}

/**
 * `regress`: runs the estimator over every recording of the regression set and prints a
 * pass/fail table; status 0 only if every entry passes. `regress add R...` lists recordings.
 */
internal fun regress(raw: List<String>): Int =
    if (raw.firstOrNull() == "add") regressAdd(raw.drop(1)) else regressRun(raw)

private fun regressAdd(raw: List<String>): Int {
    val args = Args(raw, valued = setOf("--tolerance", "--experiment"))
    val tolerance = args.number("--tolerance") ?: DEFAULT_TOLERANCE_M
    require(tolerance > 0) { "--tolerance is the allowed error in metres" }
    val entries = readManifest().toMutableList()
    var added = 0
    for (recording in Workspace.select(args)) {
        val id = recording.meta.id
        val reason = unusable(recording) ?: when {
            entries.any { it.recording == id } -> "listed already"
            recording.meta.json.obj("device").str("model") == Simulator.MODEL -> "a simulation, not a measurement"
            recording.dir.parentFile.absoluteFile != Workspace.recordings.absoluteFile ->
                "not in ${Workspace.shown(Workspace.recordings)}, where the regression set looks for its recordings"
            else -> null
        }
        if (reason != null) {
            println("  skipped  $id: $reason")
            continue
        }
        val summary = Ranging.analyse(recording).summary()
        val truth = recording.meta.experiment.trueDistanceM
        val error = if (truth != null && summary.distanceM != null) summary.distanceM!! - truth else null
        if (truth != null && (error == null || Math.abs(error) > tolerance)) {
            println("  skipped  $id: it does not pass now (true ${f(truth, 3)} m, estimate ${f(summary.distanceM, 4)} m), so it cannot guard anything")
            continue
        }
        entries.add(Entry(id, sha256(recording.rxFile), truth, tolerance, summary.distanceM, summary.found, summary.pings))
        added++
        println(
            "  added    $id: true ${f(truth, 3)} m, reference ${f(summary.distanceM, 4)} m in ${summary.found} of ${summary.pings} pings",
        )
    }
    if (added > 0) writeManifest(entries.sortedBy { it.recording })
    println()
    println("  $added added; the regression set holds ${entries.size} recordings (${Workspace.shown(Workspace.manifest)})")
    return 0
}

private fun regressRun(raw: List<String>): Int {
    Args(raw)
    val entries = readManifest()
    if (entries.isEmpty()) {
        println("  the regression set is empty; list recordings with: surround regress add R...")
        return 0
    }
    println("Regression set: ${entries.size} recordings, estimator \"${RangeAnalyser.ESTIMATOR}\"")
    println()
    val width = maxOf(9, entries.maxOf { it.recording.length })
    println("  ${"recording".padEnd(width)}  true m    now m  error cm  allowed cm  against reference  verdict")
    var passed = 0
    var missing = 0
    for (e in entries) {
        val dir = File(Workspace.recordings, e.recording)
        var now = "–"
        var error = "–"
        var change = "–"
        val verdict: String
        if (!RecordingFiles.isRecording(dir)) {
            missing++
            verdict = "MISSING: the recording is not on this computer"
        } else {
            val recording = Recording(dir)
            val problems = ArrayList<String>()
            if (sha256(recording.rxFile) != e.sha256) problems.add("rx.wav is not the file that was listed")
            unusable(recording)?.let { problems.add(it) }
            if (problems.isEmpty()) {
                val s = Ranging.analyse(recording).summary()
                now = f(s.distanceM, 4)
                if (e.trueDistanceM != null) {
                    val err = s.distanceM?.minus(e.trueDistanceM)
                    error = signed(err?.times(100), 2)
                    if (err == null) problems.add("no distance") else if (Math.abs(err) > e.toleranceM) problems.add("error above the allowed")
                }
                val same = when {
                    s.distanceM == null && e.referenceM == null -> true
                    s.distanceM == null || e.referenceM == null -> false
                    else -> Math.abs(s.distanceM!! - e.referenceM) <= Agreement.DISTANCE_TOLERANCE_M
                }
                change = when {
                    !same -> "changed from ${f(e.referenceM, 4)} m"
                    s.found != e.referenceFound || s.pings != e.referencePings -> "found ${s.found}/${s.pings}, was ${e.referenceFound}/${e.referencePings}"
                    else -> "same"
                }
                if (change != "same") problems.add("the result changed")
            }
            verdict = if (problems.isEmpty()) "PASS" else "FAIL: ${problems.joinToString("; ")}"
            if (problems.isEmpty()) passed++
        }
        println(
            "  ${e.recording.padEnd(width)}  ${f(e.trueDistanceM, 3).padStart(6)}  ${now.padStart(7)}  ${error.padStart(8)}  " +
                "${(if (e.trueDistanceM == null) "–" else f(e.toleranceM * 100, 1)).padStart(10)}  ${change.padEnd(17)}  $verdict",
        )
    }
    println()
    println("  $passed passed, ${entries.size - passed - missing} failed, $missing missing")
    return if (passed == entries.size) 0 else 1
}
