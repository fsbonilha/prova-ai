package ai.prova.quality

import java.io.File

/** A line of a repository file, for violation messages ("path:line: text"). */
internal data class Line(val file: File, val number: Int, val text: String) {
    override fun toString(): String = "${Repo.relative(file)}:$number: ${text.trim()}"
}

/** Read-only view of the repository that the rules check. */
internal object Repo {
    val root: File = File(
        requireNotNull(System.getProperty("prova.rootDir")) { "System property prova.rootDir is not set" },
    )

    private val skippedDirectories = setOf("build", ".gradle", ".git", ".kotlin", ".claude", ".idea")

    /** Every file whose name ends with [suffix], outside build output and tool directories. */
    fun files(suffix: String): List<File> =
        root.walkTopDown()
            .onEnter { it == root || it.name !in skippedDirectories }
            .filter { it.isFile && it.name.endsWith(suffix) }
            .toList()

    fun relative(file: File): String = file.relativeTo(root).invariantSeparatorsPath

    /** Gradle path of the module that owns [file] (e.g. ":tryon:engine"), or ":" for the root. */
    fun modulePath(file: File): String {
        var dir = file.parentFile
        while (dir != root && !File(dir, "build.gradle.kts").isFile) {
            dir = dir.parentFile
        }
        return if (dir == root) ":" else ":" + relative(dir).replace('/', ':')
    }

    /** True for files under build-logic and quality: the gates themselves (protected). */
    fun isGateFile(file: File): Boolean =
        relative(file).let { it.startsWith("build-logic/") || it.startsWith("quality/") }

    /** Kotlin files of production source sets (src/main, src/debug, src/release). */
    fun mainKotlinFiles(): List<File> =
        files(".kt").filter { file ->
            val path = relative(file)
            !isGateFile(file) && MAIN_SOURCE_SETS.any { "/src/$it/" in path }
        }

    fun lines(file: File): List<Line> = file.readLines().mapIndexed { index, text -> Line(file, index + 1, text) }

    private val MAIN_SOURCE_SETS = listOf("main", "debug", "release")
}
