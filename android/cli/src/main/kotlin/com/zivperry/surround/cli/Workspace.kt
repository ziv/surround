package com.zivperry.surround.cli

import com.zivperry.surround.core.RecordingFiles
import java.io.File
import java.util.Properties

/** Where things are on the computer: the repository, its recordings, and the Android tools. */
object Workspace {
    /** The repository root, found by walking up from the working directory. */
    val root: File by lazy {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "android/settings.gradle.kts").isFile) dir = dir.parentFile
        dir ?: File("").absoluteFile
    }

    /** Recordings pulled from the phone. Not in git. */
    val recordings: File get() = File(root, "data/recordings")

    /** `adb` from the SDK that the Android build uses, so no second copy has to be on the path. */
    fun adb(): String {
        val candidates = ArrayList<File>()
        val local = File(root, "android/local.properties")
        if (local.isFile) {
            val properties = Properties()
            local.inputStream().use { properties.load(it) }
            properties.getProperty("sdk.dir")?.let { candidates.add(File(it)) }
        }
        for (name in listOf("ANDROID_HOME", "ANDROID_SDK_ROOT")) System.getenv(name)?.let { candidates.add(File(it)) }
        for (sdk in candidates) {
            for (name in listOf("adb", "adb.exe")) {
                val adb = File(sdk, "platform-tools/$name")
                if (adb.isFile) return adb.path
            }
        }
        return "adb"
    }

    /**
     * A recording by path, by folder name, by a part of the name that fits only one, or "latest".
     * The error says what was looked for and where.
     */
    fun findRecording(target: String): File {
        val direct = File(target)
        if (RecordingFiles.isRecording(direct)) return direct.absoluteFile
        val known = recordings.listFiles { f -> RecordingFiles.isRecording(f) }?.sortedBy { it.name } ?: emptyList()
        if (target == "latest") return known.lastOrNull() ?: throw IllegalArgumentException("no recordings in ${recordings.path}")
        val matches = known.filter { it.name == target }.ifEmpty { known.filter { target in it.name } }
        return when (matches.size) {
            1 -> matches[0]
            0 -> throw IllegalArgumentException("no recording '$target' here or in ${recordings.path}")
            else -> throw IllegalArgumentException("'$target' fits ${matches.size} recordings: ${matches.joinToString { it.name }}")
        }
    }
}
