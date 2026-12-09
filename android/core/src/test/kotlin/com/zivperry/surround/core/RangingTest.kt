package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RangingTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val sampleRate = 48_000
    private val periods = 60
    private val start = 1_797_000_000_000L

    private fun simulate(name: String, distanceM: Double?, walking: Boolean = false, seed: Long = 1): Recording {
        val delay = distanceM?.let { Simulator.delayFor(it, sampleRate) }
        val truth = delay?.let { Simulator.rangeOf(it, sampleRate) }
        return Simulator.write(
            dir = File(temp.root, name),
            experiment = ExperimentInfo(id = "T", target = "wall", trueDistanceM = truth, walking = walking),
            echoes = if (delay == null) emptyList() else listOf(Arrival(delay, Synthetic.wallGain(truth!!))),
            periods = periods,
            startedEpochMs = start,
            seed = seed,
        )
    }

    @Test
    fun simulatedWallsAreRangedWithinTwoMillimetres() {
        for (distance in listOf(0.2, 0.3, 0.5, 0.7, 0.9)) {
            val rec = simulate("wall-$distance", distance)
            val truth = rec.meta.experiment.trueDistanceM!!
            val summary = Ranging.analyse(rec).summary()
            assertEquals("pings at $distance m", periods - IntegrityTracker.WARMUP_PROFILES, summary.pings)
            assertEquals("found at $distance m", summary.pings, summary.found)
            assertEquals("distance at $distance m", truth, summary.distanceM!!, 0.002)
            assertTrue(summary.lowM!! <= summary.distanceM!! && summary.distanceM!! <= summary.highM!!)
            assertEquals(20 * StrictMath.log10(Synthetic.wallGain(truth)), summary.levelDb!!, 0.5)
        }
    }

    @Test
    fun analysisStartsAfterTheWarmUp() {
        val analyser = Ranging.analyse(simulate("warmup", 0.5))
        assertEquals(IntegrityTracker.WARMUP_PROFILES + 1, analyser.pings.first().period)
        assertEquals(periods, analyser.pings.last().period)
    }

    @Test
    fun storedAnalysisEqualsTheRecomputedOneToTheLastBit() {
        val rec = simulate("same", 0.4)
        assertEquals(RecordingFiles.SCHEMA, rec.meta.schema)
        val computer = Ranging.analyse(rec)
        val agreement = Ranging.compare(rec.pings()!!, computer.pings, rec.profile(), computer.meanLevelDb())
        assertEquals(periods - IntegrityTracker.WARMUP_PROFILES, agreement.pings)
        assertEquals(0, agreement.unmatched)
        assertTrue(
            "distance ${agreement.distanceM} m, level ${agreement.levelDb} dB, profile ${agreement.profileDb} dB",
            agreement.identical,
        )
        // The summary in the metadata is the same summary.
        val stored = rec.meta.range!!
        val again = computer.summary()
        assertEquals(again.distanceM!!, stored.distanceM!!, 0.0)
        assertEquals(again.found, stored.found)
        assertEquals(again.levelDb!!, stored.levelDb!!, 0.0)
    }

    @Test
    fun privacyFilterHardlyChangesTheRange() {
        val rec = simulate("filtered", 0.6, walking = true)
        assertTrue(rec.meta.privacyFilter)
        val computer = Ranging.analyse(rec)
        val agreement = Ranging.compare(rec.pings()!!, computer.pings, rec.profile(), computer.meanLevelDb())
        println("privacy filter: distance ${agreement.distanceM} m, level ${agreement.levelDb} dB, noise ${agreement.noiseDb} dB, profile ${agreement.profileDb} dB, detection ${agreement.detectionDiffers}, unmatched ${agreement.unmatched}")
        // The stored samples went through the filter and the phone's analysis did not, so the two
        // are not identical. The distance and the echo level hardly move; the noise level, which
        // is a median over weak samples, moves a little more.
        assertFalse(agreement.identical)
        assertEquals(0, agreement.detectionDiffers)
        assertTrue(agreement.distanceM < Agreement.DISTANCE_TOLERANCE_M / 100)
        assertTrue(agreement.levelDb < Agreement.LEVEL_TOLERANCE_DB / 100)
        assertTrue(agreement.noiseDb < 0.2)
    }

    @Test
    fun openSpaceGivesNoDistance() {
        val summary = Ranging.analyse(simulate("open", null)).summary()
        assertEquals(0, summary.found)
        assertNull(summary.distanceM)
        assertNull(summary.levelDb)
        assertNotNull(summary.noiseDb)
        assertTrue("noise ${summary.noiseDb} dB", summary.noiseDb!! < -60)
    }

    @Test
    fun aRecordingReportsADistanceOnlyWhenMostPingsDo() {
        fun ping(period: Int, d: Double?) = PingRange(period, -7.0, d, d?.let { -20.0 }, -60.0)
        val half = RangeSummary.of(listOf(ping(1, 0.5), ping(2, null), ping(3, 0.52), ping(4, null)))
        assertEquals(2, half.found)
        assertNull(half.distanceM)
        val most = RangeSummary.of(listOf(ping(1, 0.5), ping(2, 0.9), ping(3, 0.52), ping(4, null)))
        assertEquals(0.52, most.distanceM!!, 0.0)
        assertEquals(0.5, most.lowM!!, 0.0)
        assertEquals(0.9, most.highM!!, 0.0)
        val even = RangeSummary.of(listOf(ping(1, 0.5), ping(2, 0.6)))
        assertEquals(0.55, even.distanceM!!, 1e-12)
        assertNull(RangeSummary.of(emptyList()).distanceM)
    }

    @Test
    fun summaryRoundTripsThroughJson() {
        val summary = Ranging.analyse(simulate("json", 0.3)).summary()
        val back = RangeSummary.fromJson(Json.parseObject(Json.write(summary.toJson())))
        assertEquals(summary.pings, back.pings)
        assertEquals(summary.found, back.found)
        assertEquals(summary.distanceM!!, back.distanceM!!, 0.0)
        assertEquals(summary.lowM!!, back.lowM!!, 0.0)
        assertEquals(summary.highM!!, back.highM!!, 0.0)
        assertEquals(summary.levelDb!!, back.levelDb!!, 0.0)
        assertEquals(summary.noiseDb!!, back.noiseDb!!, 0.0)
    }

    @Test
    fun pingAndProfileFilesKeepEveryBit() {
        val pings = listOf(
            PingRange(13, -7.123456789012345, 1.0 / 3.0, -20.000000000000004, -61.5),
            PingRange(14, -7.0, null, null, -1e-300),
            PingRange(15, 0.1 + 0.2, 4.9e-324, Double.MAX_VALUE, -60.0),
        )
        val file = temp.newFile("pings.csv")
        RangeFiles.writePings(file, pings)
        assertEquals(RangeFiles.PINGS_HEADER, file.readLines().first())
        val back = RangeFiles.readPings(file)
        assertEquals(3, back.size)
        for ((a, b) in pings.zip(back)) {
            assertEquals(a.period, b.period)
            assertEquals(a.directDb, b.directDb, 0.0)
            assertEquals(a.distanceM, b.distanceM)
            assertEquals(a.levelDb, b.levelDb)
            assertEquals(a.noiseDb, b.noiseDb, 0.0)
        }
        assertTrue(Ranging.compare(pings, back).identical)

        val levels = doubleArrayOf(0.0, -12.345678901234567, -160.0, 1.0 / 7.0)
        val profile = temp.newFile("profile.csv")
        RangeFiles.writeProfile(profile, 343.0 / 96_000, levels)
        assertTrue(levels.contentEquals(RangeFiles.readProfile(profile)))
    }

    @Test
    fun compareCountsWhatDiffers() {
        val a = listOf(PingRange(13, -7.0, 0.5, -20.0, -60.0), PingRange(14, -7.0, 0.5, -20.0, -60.0), PingRange(15, -7.0, null, null, -60.0))
        val b = listOf(PingRange(13, -7.0, 0.5004, -20.3, -60.0), PingRange(14, -7.0, null, null, -59.5), PingRange(16, -7.0, 0.5, -20.0, -60.0))
        val agreement = Ranging.compare(a, b, doubleArrayOf(-10.0, -20.0), doubleArrayOf(-10.0, -20.5))
        assertEquals(2, agreement.pings)
        assertEquals(2, agreement.unmatched)
        assertEquals(1, agreement.detectionDiffers)
        assertEquals(0.0004, agreement.distanceM, 1e-12)
        assertEquals(0.3, agreement.levelDb, 1e-12)
        assertEquals(0.5, agreement.noiseDb, 1e-12)
        assertEquals(0.5, agreement.profileDb!!, 1e-12)
        assertFalse(agreement.identical)
        assertFalse(agreement.withinTolerance)
    }

    @Test
    fun inspectionNoticesAMissingOrAlteredAnalysis() {
        val altered = simulate("altered", 0.5)
        val pings = altered.pings()!!
        val moved = pings.mapIndexed { i, p ->
            if (i == 20) PingRange(p.period, p.directDb, p.distanceM!! + 0.001, p.levelDb, p.noiseDb) else p
        }
        RangeFiles.writePings(altered.pingsFile, moved)
        val problems = Inspector.inspect(altered).problems
        assertEquals(1, problems.size)
        assertTrue(problems[0], problems[0].startsWith("the phone's range analysis differs"))

        val missing = simulate("missing", 0.5)
        assertTrue(missing.pingsFile.delete())
        assertEquals(listOf("pings.csv is missing"), Inspector.inspect(missing).problems)
    }

    @Test
    fun simulatedRecordingPassesInspection() {
        val rec = simulate("inspect", 0.5)
        val report = Inspector.inspect(rec)
        assertEquals(emptyList<String>(), report.problems)
        assertTrue(report.agreement!!.identical)
        assertEquals(report.range!!.summary().distanceM!!, rec.meta.range!!.distanceM!!, 0.0)
        assertEquals(Simulator.MODEL, rec.meta.json.obj("device").str("model"))
        assertFalse(rec.meta.integrity.isVoid)
    }
}
