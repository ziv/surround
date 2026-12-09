package com.zivperry.surround.cli

import com.zivperry.surround.core.SelfTest
import kotlin.system.exitProcess

private val USAGE = """
    surround: offline tools for the smartphone sonar research

    usage: surround <command>

    commands:
      selftest             check the processing core against synthetic input with known answers
      pull [--serial S]    copy new recordings from the phone to data/recordings/ and verify their sizes
      inspect R [--all]    print a recording's metadata, integrity measures and direct path per period
      tap R                the clock check: time one tap or vibration in the microphone and the accelerometer
      help                 show this text

    R is a recording: a folder, a name in data/recordings/, a part of a name, or "latest".
""".trimIndent()

fun main(args: Array<String>) {
    val rest = args.drop(1)
    val code = when (val command = args.firstOrNull()) {
        "selftest" -> selfTest()
        "pull" -> guarded { pull(rest) }
        "inspect" -> guarded { inspect(rest) }
        "tap" -> guarded { tap(rest) }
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

/** Runs a command and turns what it throws into one line and exit code 2. */
private fun guarded(command: () -> Int): Int = try {
    command()
} catch (e: Exception) {
    System.err.println("surround: ${e.message ?: e.javaClass.simpleName}")
    2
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
