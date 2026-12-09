package com.zivperry.surround.cli

import com.zivperry.surround.core.Recording
import com.zivperry.surround.core.RecordingFiles
import com.zivperry.surround.core.RecordingMeta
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

    /** Tables and plots that the tool writes. Not in git: every one of them can be computed again. */
    val reports: File get() = File(root, "data/reports")

    /** The list of recordings with known answers. In git. */
    val manifest: File get() = File(root, "data/regression.json")

    /** [file] as the user would type it from where they are. */
    fun shown(file: File): String {
        val here = File("").absoluteFile.toPath()
        val path = file.absoluteFile.toPath()
        return if (path.startsWith(here)) here.relativize(path).toString() else path.toString()
    }

    /** Every complete recording in [recordings], oldest first. */
    fun known(): List<File> =
        recordings.listFiles { f -> RecordingFiles.isRecording(f) }?.sortedBy { it.name } ?: emptyList()

    /**
     * The recordings that a command line names: each plain argument as [findRecording] reads it,
     * and with `--experiment ID` every recording of that experiment. Oldest first, none twice.
     */
    fun select(args: Args): List<Recording> {
        val dirs = LinkedHashMap<String, File>()
        for (target in args.positional) findRecording(target).let { dirs[it.path] = it }
        args.value("--experiment")?.let { id ->
            val matching = known().filter { dir ->
                runCatching { RecordingMeta.parse(File(dir, RecordingFiles.META).readText()).experiment.id == id }.getOrDefault(false)
            }
            require(matching.isNotEmpty()) { "no recording of experiment '$id' in ${recordings.path}" }
            for (dir in matching) dirs[dir.path] = dir
        }
        require(dirs.isNotEmpty()) { "name at least one recording, or an experiment with --experiment ID" }
        return dirs.values.sortedBy { it.name }.map { Recording(it) }
    }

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
        val known = known()
        if (target == "latest") return known.lastOrNull() ?: throw IllegalArgumentException("no recordings in ${recordings.path}")
        val matches = known.filter { it.name == target }.ifEmpty { known.filter { target in it.name } }
        return when (matches.size) {
            1 -> matches[0]
            0 -> throw IllegalArgumentException("no recording '$target' here or in ${recordings.path}")
            else -> throw IllegalArgumentException("'$target' fits ${matches.size} recordings: ${matches.joinToString { it.name }}")
        }
    }
}

/**
 * A command's arguments: plain ones in order, and options. An option in [valued] takes the
 * argument after it as its value; any other option is a switch.
 */
class Args(raw: List<String>, valued: Set<String> = emptySet(), switches: Set<String> = emptySet()) {
    val positional = ArrayList<String>()
    private val values = HashMap<String, String>()
    private val on = HashSet<String>()

    init {
        var i = 0
        while (i < raw.size) {
            val a = raw[i]
            when {
                a in valued -> {
                    values[a] = raw.getOrNull(i + 1) ?: throw IllegalArgumentException("$a needs a value")
                    i++
                }
                a in switches -> on.add(a)
                a.startsWith("--") -> throw IllegalArgumentException("unknown option $a")
                else -> positional.add(a)
            }
            i++
        }
    }

    fun value(name: String): String? = values[name]

    fun number(name: String): Double? = values[name]?.let {
        it.toDoubleOrNull() ?: throw IllegalArgumentException("$name needs a number, got '$it'")
    }

    fun has(name: String): Boolean = name in on
}
