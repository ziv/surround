package com.zivperry.surround.cli

import com.zivperry.surround.core.EchoProfile
import com.zivperry.surround.core.Json
import com.zivperry.surround.core.RangeAnalyser
import com.zivperry.surround.core.int
import com.zivperry.surround.core.num
import com.zivperry.surround.core.str
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * `browser-cal`: the wall calibration that the browser prototype saved on 2026-12-07, read
 * again. Each report holds the echo profiles of its pings, so the frozen estimator can be run
 * over them here. The result is the table that Gate G0 has to reproduce with the native app.
 *
 * The true distance was measured along the phone's axis. Because the phone hears the shortest
 * way to the wall, the expected echo range is that distance times the cosine of the angle
 * between the axis and the wall's normal, which the page took from the orientation sensor.
 */
internal fun browserCal(raw: List<String>): Int {
    val args = Args(raw)
    val dir = args.positional.firstOrNull()?.let { File(it) } ?: File(Workspace.root, "prechecks/reports")
    val files = dir.listFiles { f -> f.name.startsWith("cal-") && f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()
    require(files.isNotEmpty()) { "no calibration reports (cal-*.json) in ${dir.path}" }

    println("Browser calibration: ${files.size} measurements in ${Workspace.shown(dir)}")
    println("  \"page\" is what the calibration page reported; \"frozen\" is the prototype estimator of Gate G0 over the same pings")
    println()
    println("  measured      true m  angle °  expected m   page m  error cm  frozen m  error cm  found  level dB")
    val csv = StringBuilder(
        "report,true_along_axis_m,incidence_deg,expected_m,page_estimate_m,page_error_m,frozen_estimate_m,frozen_error_m,found,pings,level_db\n",
    )
    for (file in files) {
        val j = Json.parseObject(file.readText())
        if (j.str("type") != "cal") continue
        val m = j.int("M") ?: continue
        val sampleRate = j.int("sampleRate") ?: continue
        val pings = j.int("pings") ?: continue
        val trueM = j.num("trueM") ?: continue
        val angle = j.num("incidenceDeg") ?: Math.abs(j.num("pitchDeg") ?: 0.0)
        val expected = trueM * Math.cos(Math.toRadians(angle))
        val page = j.num("estimateM")

        val bytes = Base64.getDecoder().decode(j.str("profilesFloat32Base64") ?: continue)
        val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        require(floats.remaining() == pings * 2 * m) { "${file.name}: ${floats.remaining()} values for $pings pings of $m samples" }
        // Per ping: the real parts, then the imaginary parts. The page had dropped its own warm-up.
        val analyser = RangeAnalyser(sampleRate, m, warmupPeriods = 0)
        for (p in 0 until pings) {
            val re = DoubleArray(m) { floats.get(p * 2 * m + it).toDouble() }
            val im = DoubleArray(m) { floats.get(p * 2 * m + m + it).toDouble() }
            analyser.push(p + 1, j.num("directGainDb") ?: Double.NaN, EchoProfile(re, im, false))
        }
        val s = analyser.summary()
        val time = file.name.removePrefix("cal-2026-12-07T").removeSuffix(".json").take(8)
        println(
            "  ${time.padEnd(12)}  ${f(trueM, 2).padStart(6)}  ${f(angle, 1).padStart(7)}  ${f(expected, 3).padStart(10)}  " +
                "${f(page, 3).padStart(7)}  ${signed(page?.minus(expected)?.times(100), 1).padStart(8)}  " +
                "${f(s.distanceM, 3).padStart(8)}  ${signed(s.distanceM?.minus(expected)?.times(100), 1).padStart(8)}  " +
                "${"${s.found}/${s.pings}".padEnd(5)}  ${f(s.levelDb, 1).padStart(8)}",
        )
        csv.append(
            listOf(
                file.name, trueM, angle, expected, page, page?.minus(expected), s.distanceM, s.distanceM?.minus(expected),
                s.found, s.pings, s.levelDb,
            ).joinToString(",") { it?.toString() ?: "" },
        ).append('\n')
    }
    val table = File(Workspace.reports, "browser-calibration.csv")
    table.parentFile.mkdirs()
    table.writeText(csv.toString())
    println()
    row("table", Workspace.shown(table))
    return 0
}
