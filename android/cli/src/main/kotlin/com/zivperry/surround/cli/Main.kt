package com.zivperry.surround.cli

import com.zivperry.surround.core.SelfTest
import kotlin.system.exitProcess

private val USAGE = """
    surround: offline tools for the smartphone sonar research

    usage: surround <command>

    commands:
      selftest   check the processing core against synthetic input with known answers
      help       show this text
""".trimIndent()

fun main(args: Array<String>) {
    val code = when (val command = args.firstOrNull()) {
        "selftest" -> selfTest()
        null, "help", "--help", "-h" -> {
            println(USAGE)
            0
        }
        else -> {
            System.err.println("unknown command: $command\n")
            System.err.println(USAGE)
            2
        }
    }
    exitProcess(code)
}

/** Prints one line per check and returns the exit code: 0 if every check passed. */
private fun selfTest(): Int {
    val report = SelfTest.run()
    val width = report.checks.maxOf { it.name.length }
    for (check in report.checks) {
        println("  ${if (check.passed) "PASS" else "FAIL"}  ${check.name.padEnd(width)}  ${check.detail}")
    }
    val passed = report.checks.count { it.passed }
    println()
    println("  digest   ${report.digest}")
    println(
        "  runtime  ${System.getProperty("java.vm.name")} ${System.getProperty("java.version")}, " +
            "${System.getProperty("os.name")} ${System.getProperty("os.arch")}",
    )
    println("  $passed of ${report.checks.size} checks passed")
    return if (report.passed) 0 else 1
}
