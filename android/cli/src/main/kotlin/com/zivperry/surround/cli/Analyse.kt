package com.zivperry.surround.cli

import com.zivperry.surround.core.Agreement
import com.zivperry.surround.core.IntegrityTracker
import com.zivperry.surround.core.PrototypeRange
import com.zivperry.surround.core.RangeAnalyser
import com.zivperry.surround.core.RangeSummary
import com.zivperry.surround.core.Ranging
import com.zivperry.surround.core.Recording
import com.zivperry.surround.core.SignalSpec
import com.zivperry.surround.core.Simulator
import com.zivperry.surround.core.obj
import com.zivperry.surround.core.str
import java.io.File
import java.util.Locale

/** One recording with its range computed again on this computer, and compared with what the phone stored. */
internal class Ranged(val recording: Recording, val analyser: RangeAnalyser) {
    val meta = recording.meta
    val summary: RangeSummary = analyser.summary()
    val levels: DoubleArray = analyser.meanLevelDb()
    val truthM: Double? = meta.experiment.trueDistanceM
    val errorM: Double? = if (truthM != null && summary.distanceM != null) summary.distanceM!! - truthM else null
    val simulated: Boolean = meta.json.obj("device").str("model") == Simulator.MODEL

    /** Null when the phone stored no analysis of its own (recordings made before schema 2). */
    val agreement: Agreement? =
        recording.pings()?.let { Ranging.compare(it, analyser.pings, recording.profile(), levels) }

    fun agreementText(): String {
        val a = agreement ?: return "phone stored none"
        return when {
            a.identical -> "identical"
            meta.privacyFilter -> String.format(Locale.ROOT, "filtered: %.4f mm, %.4f dB", a.distanceM * 1000, a.levelDb)
            a.withinTolerance -> String.format(Locale.ROOT, "within %.4f mm, %.4f dB", a.distanceM * 1000, a.levelDb)
            else -> String.format(
                Locale.ROOT, "DIFFERS: %.4f mm, %.4f dB, %d detections, %d pings unmatched",
                a.distanceM * 1000, maxOf(a.levelDb, a.noiseDb), a.detectionDiffers, a.unmatched,
            )
        }
    }
}

/** Why [recording] cannot be analysed, or null if it can. */
internal fun unusable(recording: Recording): String? {
    val meta = recording.meta
    return when {
        meta.integrity.isVoid -> "VOID: ${meta.integrity.voidReasons.joinToString("; ")}"
        !IntegrityTracker.usesMatchedFilter(meta.signal) -> "its ${meta.signal.kind.name.lowercase()} signal gives no echo profile"
        else -> null
    }
}

/** Analyses what can be analysed and says which recordings were left out and why. */
internal fun rangedAll(recordings: List<Recording>): List<Ranged> {
    val out = ArrayList<Ranged>()
    for (recording in recordings) {
        val reason = unusable(recording)
        if (reason != null) {
            println("  left out  ${recording.meta.id}: $reason")
            continue
        }
        out.add(Ranged(recording, Ranging.analyse(recording)))
    }
    return out
}

private fun describe(spec: SignalSpec): String = String.format(
    Locale.ROOT, "%s %.0f–%.0f kHz, %.0f ms", spec.kind.name.lowercase(), spec.f0Hz / 1000, spec.f1Hz / 1000, spec.durationS * 1000,
)

private fun deviceOf(r: Ranged): String = r.meta.json.obj("device").str("model") ?: "unknown device"

/** A name for the files of a report: given, or the experiment that all recordings share, or the first recording. */
private fun reportName(args: Args, items: List<Ranged>): String {
    val given = args.value("--name") ?: args.value("--experiment")
    val shared = items.map { it.meta.experiment.id }.distinct().singleOrNull()?.takeIf { it.isNotEmpty() && items.size > 1 }
    val name = given ?: shared ?: if (items.size == 1) items[0].meta.id else "${items[0].meta.id}_and_${items.size - 1}_more"
    return name.replace(Regex("[^A-Za-z0-9._-]+"), "-")
}

private fun write(file: File, text: String) {
    file.parentFile.mkdirs()
    file.writeText(text)
}

private class Peak(val rangeM: Double, val levelDb: Double)

/** The strongest local maxima of a profile between [fromM] and [toM] that stand above [floorDb], nearest first. */
private fun peaks(levels: DoubleArray, binM: Double, fromM: Double, toM: Double, floorDb: Double, top: Int): List<Peak> {
    val found = ArrayList<Peak>()
    val last = minOf(levels.size - 2, (toM / binM).toInt())
    for (i in maxOf(1, Math.ceil(fromM / binM).toInt())..last) {
        if (levels[i] > levels[i - 1] && levels[i] >= levels[i + 1] && levels[i] >= floorDb) found.add(Peak(i * binM, levels[i]))
    }
    return found.sortedByDescending { it.levelDb }.take(top).sortedBy { it.rangeM }
}

/**
 * `profile`: the mean echo level against range of one or more recordings, as a table and a plot.
 * Several recordings are drawn as stacked panels over one range axis.
 */
internal fun profile(raw: List<String>): Int {
    val args = Args(raw, valued = setOf("--max", "--name", "--experiment"))
    val maxM = args.number("--max") ?: 2.0
    require(maxM > 0.1) { "--max is the plotted range in metres" }
    val items = rangedAll(Workspace.select(args))
    if (items.isEmpty()) {
        println("  nothing to analyse")
        return 1
    }
    require(items.map { it.analyser.binM }.distinct().size == 1) {
        "the recordings have different sample rates, so their profiles do not share a range axis; give them one at a time"
    }
    val binM = items[0].analyser.binM

    for (r in items) {
        val s = r.summary
        println()
        println("Echo profile of ${r.meta.id}" + if (r.simulated) " (simulated)" else "")
        row("signal", describe(r.meta.signal) + ", " + deviceOf(r))
        row("pings", "${s.pings} after the warm-up")
        row("true distance", r.truthM?.let { "${f(it, 3)} m" } ?: "not given")
        row(
            "estimate",
            s.distanceM?.let { "${f(it, 3)} m in ${s.found} of ${s.pings} pings" + (r.errorM?.let { e -> ", error ${signed(e * 100, 1)} cm" } ?: "") }
                ?: "nothing within ${PrototypeRange.MAX_M} m (${s.found} of ${s.pings} pings found something)",
        )
        row("noise", "${f(s.noiseDb, 1)} dB")
        val noise = s.noiseDb ?: -60.0
        val list = peaks(r.levels, binM, 0.03, maxM, noise + 10, 8)
        if (list.isEmpty()) {
            row("echoes", "none stands 10 dB above the noise within ${f(maxM, 1)} m")
        } else {
            println("  strongest echoes within ${f(maxM, 1)} m, level relative to the direct path;")
            println("  \"re wall\" compares with a wall at that range under the calibrated law (−28 dB at 1 m, falling as 1/range)")
            println("    range m  level dB  re wall dB")
            for (p in list) {
                val wall = PrototypeRange.WALL_AT_1M_DB - 20 * Math.log10(p.rangeM)
                println(String.format(Locale.ROOT, "    %7.3f  %8.1f  %10.1f", p.rangeM, p.levelDb, p.levelDb - wall))
            }
        }
    }

    val name = reportName(args, items)
    val csv = StringBuilder("range_m")
    for (r in items) csv.append(',').append(r.meta.id)
    csv.append('\n')
    for (i in 0 until items.minOf { it.levels.size }) {
        csv.append(i * binM)
        for (r in items) csv.append(',').append(r.levels[i])
        csv.append('\n')
    }
    val table = File(Workspace.reports, "profile_$name.csv")
    write(table, csv.toString())

    val x = DoubleArray(items[0].levels.size) { it * binM }
    val panels = items.map { r ->
        val s = r.summary
        val heading = listOfNotNull(
            if (items.size > 1 || r.simulated) r.meta.id + (if (r.simulated) " (simulated)" else "") else null,
            r.truthM?.let { "true ${f(it, 3)} m" },
            s.distanceM?.let { "estimate ${f(it, 3)} m" } ?: "no estimate",
            r.errorM?.let { "error ${signed(it * 100, 1)} cm" },
        ).joinToString(" · ")
        Panel(
            heading = heading,
            curves = listOf(Curve(x, r.levels)),
            dots = listOfNotNull(
                s.distanceM?.let { Dot(it, s.levelDb ?: 0.0, "estimate ${f(it, 3)} m, ${f(s.levelDb, 1)} dB, in ${s.found} of ${s.pings} pings") },
            ),
            rules = listOfNotNull(r.truthM?.let { Rule(it, vertical = true, hover = "true distance ${f(it, 3)} m") }),
        )
    }
    val first = items[0]
    val figure = Figure(
        title = if (items.size == 1) "Echo level against range, ${first.meta.id}" else "Echo level against range, $name",
        subtitle = "Mean over the pings after the warm-up · ${describe(first.meta.signal)} · ${items.map { deviceOf(it) }.distinct().joinToString()}",
        x = Figure.ticks(0.0, maxM, 8).let { Axis("Range, m", 0.0, maxM, it, Figure.digits(it)) },
        y = Axis("dB relative to the direct path", -80.0, 0.0, listOf(0.0, -20.0, -40.0, -60.0, -80.0), 0),
        panels = panels,
        // A curve alone needs no legend: the title says what it is.
        legend = listOfNotNull(
            Key(KeyKind.CURVE, "echo level"),
            Key(KeyKind.DOT, "estimated distance").takeIf { items.any { it.summary.distanceM != null } },
            Key(KeyKind.RULE, "true distance").takeIf { items.any { it.truthM != null } },
        ).takeIf { it.size > 1 } ?: emptyList(),
        panelHeight = if (items.size == 1) 280 else 120,
    )
    val plot = File(Workspace.reports, "profile_$name.svg")
    write(plot, figure.toSvg())
    println()
    row("table", Workspace.shown(table))
    row("plot", Workspace.shown(plot))
    return 0
}

/**
 * `range`: the distance each recording gives against its ground truth, and whether the phone's
 * own analysis equals the one made here. With `--within T` it is a gate: status 0 only if every
 * error is within T metres and the phone agrees with the computer.
 */
internal fun range(raw: List<String>): Int {
    val args = Args(raw, valued = setOf("--within", "--name", "--experiment"))
    val within = args.number("--within")
    require(within == null || within > 0) { "--within is the allowed error in metres" }
    val selected = Workspace.select(args)
    val items = rangedAll(selected)
    if (items.isEmpty()) {
        println("  nothing to analyse")
        return 1
    }

    println()
    println("Range of ${items.size} recordings, estimator \"${RangeAnalyser.ESTIMATOR}\" (the browser prototype's, frozen)")
    println()
    val nameWidth = maxOf(9, items.maxOf { it.meta.id.length + if (it.simulated) 6 else 0 })
    println(
        "  ${"recording".padEnd(nameWidth)}  true m  phone m  computer m  error cm  found     5% to 95% m    level dB  phone against computer",
    )
    for (r in items) {
        val s = r.summary
        println(
            "  " + (r.meta.id + if (r.simulated) " (sim)" else "").padEnd(nameWidth) + "  " +
                f(r.truthM, 3).padStart(6) + "  " +
                f(r.meta.range?.distanceM, 4).padStart(7) + "  " +
                f(s.distanceM, 4).padStart(10) + "  " +
                signed(r.errorM?.times(100), 2).padStart(8) + "  " +
                "${s.found}/${s.pings}".padEnd(8) + "  " +
                (if (s.lowM != null) "${f(s.lowM, 3)} to ${f(s.highM, 3)}" else "–").padEnd(14) + " " +
                f(s.levelDb, 1).padStart(8) + "  " + r.agreementText(),
        )
    }

    val scored = items.filter { it.errorM != null }
    val errors = scored.map { it.errorM!! }
    println()
    row("with ground truth", "${items.count { it.truthM != null }} of ${items.size} recordings, ${scored.size} of them gave a distance")
    if (errors.isNotEmpty()) {
        val worst = scored.maxByOrNull { Math.abs(it.errorM!!) }!!
        row("mean error", "${signed(errors.average() * 100, 2)} cm")
        row("rms error", "${f(Math.sqrt(errors.sumOf { it * it } / errors.size) * 100, 2)} cm")
        row("largest error", "${signed(worst.errorM!! * 100, 2)} cm at ${f(worst.truthM, 3)} m")
    }
    val compared = items.filter { it.agreement != null }
    if (compared.isEmpty()) {
        row("phone and computer", "not compared: none of these recordings holds the phone's own analysis")
    } else {
        val identical = compared.count { it.agreement!!.identical }
        row(
            "phone and computer",
            "identical to the last bit in $identical of ${compared.size}" +
                if (compared.size < items.size) "; ${items.size - compared.size} hold no analysis by the phone" else "",
        )
    }
    val simulated = items.count { it.simulated }
    if (simulated > 0) row("simulated", "$simulated of these recordings are simulations, not measurements")

    val name = reportName(args, items)
    val csv = StringBuilder(
        "recording,device,true_distance_m,phone_distance_m,computer_distance_m,error_m,pings,found,distance_p05_m,distance_p95_m," +
            "level_db,noise_db,phone_against_computer,largest_distance_difference_m,largest_level_difference_db,privacy_filter\n",
    )
    for (r in items) {
        val s = r.summary
        val a = r.agreement
        val verdict = when {
            a == null -> "none stored"
            a.identical -> "identical"
            a.withinTolerance -> "within tolerance"
            else -> "differs"
        }
        csv.append(
            listOf(
                r.meta.id, deviceOf(r), r.truthM, r.meta.range?.distanceM, s.distanceM, r.errorM, s.pings, s.found, s.lowM, s.highM,
                s.levelDb, s.noiseDb, verdict, a?.distanceM, a?.levelDb, r.meta.privacyFilter,
            ).joinToString(",") { it?.toString() ?: "" },
        ).append('\n')
    }
    val table = File(Workspace.reports, "range_$name.csv")
    write(table, csv.toString())
    println()
    row("table", Workspace.shown(table))

    if (scored.isNotEmpty()) {
        // One tick step beyond the farthest recording, so that no marker sits on the edge.
        val farthest = scored.maxOf { it.truthM!! }
        val xStep = Figure.ticks(0.0, farthest, 6).let { it[1] - it[0] }
        val xMax = (Math.floor(farthest / xStep + 1e-9) + 1) * xStep
        val xTicks = Figure.ticks(0.0, xMax, 8)
        val span = maxOf(errors.maxOf { Math.abs(it) } * 100, (within ?: 0.0) * 100, 0.5) * 1.35
        val yTicks = Figure.ticks(-span, span, 6)
        val figure = Figure(
            title = "Range error against true distance, $name",
            subtitle = "Median distance of each recording minus the measured distance · estimator \"${RangeAnalyser.ESTIMATOR}\" · " +
                scored.map { deviceOf(it) }.distinct().joinToString(),
            x = Axis("True distance, m", 0.0, xMax, xTicks, Figure.digits(xTicks)),
            y = Axis("error, cm", -span, span, yTicks, Figure.digits(yTicks)),
            panels = listOf(
                Panel(
                    heading = "${scored.size} recordings · mean ${signed(errors.average() * 100, 2)} cm · " +
                        "rms ${f(Math.sqrt(errors.sumOf { it * it } / errors.size) * 100, 2)} cm",
                    dots = scored.map {
                        Dot(it.truthM!!, it.errorM!! * 100, "${it.meta.id}: true ${f(it.truthM, 3)} m, error ${signed(it.errorM!! * 100, 2)} cm")
                    },
                    rules = listOf(Rule(0.0, vertical = false, hover = "no error")) + if (within == null) {
                        emptyList()
                    } else {
                        listOf(
                            Rule(within * 100, false, "allowed error +${f(within * 100, 1)} cm", "allowed: +${f(within * 100, 1)} cm"),
                            Rule(-within * 100, false, "allowed error −${f(within * 100, 1)} cm", "−${f(within * 100, 1)} cm"),
                        )
                    },
                ),
            ),
        )
        val plot = File(Workspace.reports, "range_$name.svg")
        write(plot, figure.toSvg())
        row("plot", Workspace.shown(plot))
    }

    if (within == null) return 0

    // The gate: every recording that can be analysed must measure within the limit and agree with the
    // phone. A void recording is no data at all, so it neither passes nor fails; it was named above.
    val failures = ArrayList<String>()
    for (r in items) {
        val id = r.meta.id
        when {
            r.truthM == null -> failures.add("$id has no ground truth")
            r.errorM == null -> failures.add("$id gave no distance")
            Math.abs(r.errorM) > within -> failures.add("$id is off by ${signed(r.errorM * 100, 2)} cm")
        }
        val a = r.agreement
        when {
            a == null -> failures.add("$id holds no analysis by the phone to compare with")
            r.meta.privacyFilter -> {} // the stored samples are filtered and the phone's analysis was not
            !a.withinTolerance -> failures.add("$id: phone and computer differ (${r.agreementText()})")
        }
    }
    println()
    println(
        "Gate: every error within ${f(within * 100, 1)} cm, and the phone's distances equal to the computer's within " +
            "${Agreement.DISTANCE_TOLERANCE_M * 1000} mm and ${Agreement.LEVEL_TOLERANCE_DB} dB",
    )
    for (failure in failures) println("  $failure")
    val note = if (simulated > 0) " (on simulated recordings: this shows that the tool works, not that the phone does)" else ""
    if (items.size < selected.size) println("  ${selected.size - items.size} recordings were left out and do not count")
    println(if (failures.isEmpty()) "Verdict: PASS$note" else "Verdict: FAIL$note")
    return if (failures.isEmpty()) 0 else 1
}
