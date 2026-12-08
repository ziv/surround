package com.zivperry.surround.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfTestTest {
    @Test
    fun everyCheckPasses() {
        val report = SelfTest.run()
        for (check in report.checks) assertTrue("${check.name}: ${check.detail}", check.passed)
        assertTrue(report.passed)
        assertTrue(report.checks.size >= 6)
    }

    @Test
    fun digestIsStable() {
        val first = SelfTest.run().digest
        assertEquals(16, first.length)
        assertEquals(first, SelfTest.run().digest)
    }
}
