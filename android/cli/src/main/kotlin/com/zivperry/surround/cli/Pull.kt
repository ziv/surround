package com.zivperry.surround.cli

import com.zivperry.surround.core.RecordingFiles
import com.zivperry.surround.core.RecordingMeta
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val PACKAGE = "com.zivperry.surround"
private const val REMOTE = "/sdcard/Android/data/$PACKAGE/files/recordings"
private const val INCOMING = ".incoming"

private class Output(val code: Int, val text: String)

private class Adb(private val executable: String) {
    var serial: String? = null

    fun run(vararg args: String): Output {
        val command = ArrayList<String>()
        command.add(executable)
        serial?.let {
            command.add("-s")
            command.add(it)
        }
        command.addAll(args)
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (e: java.io.IOException) {
            throw IllegalStateException("cannot run adb ($executable): ${e.message}")
        }
        val text = process.inputStream.bufferedReader().readText()
        return Output(process.waitFor(), text)
    }

    /** Serial numbers of the attached devices that are ready. */
    fun devices(): List<String> = run("devices").text.lines().drop(1).mapNotNull { line ->
        val fields = line.trim().split(Regex("\\s+"))
        if (fields.size >= 2 && fields[1] == "device") fields[0] else null
    }
}

/**
 * Copies the recordings that are on the phone and not yet on the computer to `data/recordings/`.
 * A recording arrives under a temporary name and gets its own only after every file's size has
 * been compared with the phone's. Nothing on the computer is ever overwritten.
 */
internal fun pull(args: List<String>): Int {
    val adb = Adb(Workspace.adb())
    val asked = args.indexOf("--serial").let { if (it >= 0) args.getOrNull(it + 1) else null }
    val ready = adb.devices()
    val phones = ready.filterNot { it.startsWith("emulator-") }
    adb.serial = asked ?: when {
        ready.isEmpty() -> throw IllegalStateException("no phone is attached, or USB debugging is not authorised")
        ready.size == 1 -> ready[0]
        phones.size == 1 -> phones[0]
        else -> throw IllegalStateException("several devices are attached (${ready.joinToString()}); choose one with --serial")
    }
    println("  device   ${adb.serial}")

    // One line per file: size and path.
    val listing = adb.run("shell", "find $REMOTE -mindepth 2 -maxdepth 2 -type f -exec stat -c '%s %n' {} +")
    if (listing.code != 0 && "No such file" in listing.text) {
        println("  the phone holds no recordings yet")
        return 0
    }
    check(listing.code == 0) { "cannot list the recordings on the phone: ${listing.text.trim()}" }
    val remote = LinkedHashMap<String, MutableMap<String, Long>>()
    for (line in listing.text.lines()) {
        val match = Regex("^(\\d+) $REMOTE/([^/]+)/([^/]+)$").find(line.trim()) ?: continue
        remote.getOrPut(match.groupValues[2]) { LinkedHashMap() }[match.groupValues[3]] = match.groupValues[1].toLong()
    }

    val target = Workspace.recordings
    val incoming = File(target, INCOMING)
    var pulled = 0
    var present = 0
    var failed = 0
    for ((name, files) in remote.toSortedMap()) {
        if (name.endsWith(RecordingFiles.PARTIAL_SUFFIX) || RecordingFiles.META !in files) {
            println("  skipped  $name (not complete on the phone)")
            continue
        }
        val local = File(target, name)
        if (local.exists()) {
            val differing = files.filter { (file, size) -> File(local, file).length() != size }.keys
            if (differing.isEmpty()) {
                present++
            } else {
                failed++
                println("  CONFLICT $name is here already but differs from the phone in ${differing.joinToString()}; left as it is")
            }
            continue
        }
        // The temporary folder holds only this tool's own unfinished copies.
        incoming.deleteRecursively()
        check(incoming.mkdirs()) { "cannot create ${incoming.path}" }
        val copy = adb.run("pull", "$REMOTE/$name", incoming.path)
        val arrived = File(incoming, name)
        val wrong = files.filter { (file, size) -> File(arrived, file).length() != size }.keys
        if (copy.code != 0 || wrong.isNotEmpty()) {
            failed++
            println("  FAILED   $name: " + if (copy.code != 0) copy.text.trim().lines().last() else "wrong size of ${wrong.joinToString()}")
            continue
        }
        Files.move(arrived.toPath(), local.toPath(), StandardCopyOption.ATOMIC_MOVE)
        pulled++
        val meta = runCatching { RecordingMeta.parse(File(local, RecordingFiles.META).readText()) }.getOrNull()
        val verdict = when {
            meta == null -> "metadata unreadable"
            meta.integrity.isVoid -> "VOID: ${meta.integrity.voidReasons.joinToString("; ")}"
            else -> "good"
        }
        println("  pulled   $name  ${megabytes(files.values.sum())}, ${files.size} files, $verdict")
    }
    incoming.deleteRecursively()
    println()
    println("  $pulled pulled, $present already here, $failed failed; recordings are in ${target.path}")
    return if (failed == 0) 0 else 1
}

internal fun megabytes(bytes: Long): String = String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6)
