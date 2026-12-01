package prova.buildlogic

import info.solidsoft.gradle.pitest.PitestPluginExtension
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register
import javax.xml.parsers.DocumentBuilderFactory
import pl.droidsonroids.gradle.pitest.PitestPluginExtension as AndroidPitestPluginExtension

/**
 * Modules whose tests must kill every mutant PIT plants, mapped to the package PIT mutates.
 * JVM modules use the PIT Gradle plugin; Android modules use its Android fork.
 */
private val MUTATION_TESTED_MODULES = mapOf(
    ":tryon:api" to "ai.prova.tryon.api",
)
private val ANDROID_MUTATION_TESTED_MODULES = mapOf(
    ":tryon:engine" to "ai.prova.tryon.engine",
)

/** Tests that check wiring rather than logic and are too slow to rerun for every mutant. */
private val SLOW_WIRING_TESTS = setOf("*GraphTest")

/**
 * false = report-only: surviving mutants are listed but do not fail the build.
 * true = gate: any mutant that is not killed fails `check`.
 * Missing reports and zero mutants fail in both modes. Only the human flips this.
 */
private const val MUTATION_GATE_ENFORCED = false

/** Kotlin-generated members with no hand-written logic; mutating them only produces noise. */
private val GENERATED_METHODS = setOf("hashCode", "toString", "component*", "copy", "copy\$default")

/** Calls the Kotlin compiler inserts (null checks, coroutine Result unwrapping), not our code. */
private val KOTLIN_RUNTIME_CALLS = setOf("kotlin.jvm.internal", "kotlin.ResultKt")

internal fun Project.configureMutationTesting() {
    val targetPackage = MUTATION_TESTED_MODULES[path] ?: return
    pluginManager.apply(libs.pluginId("pitest"))
    extensions.configure<PitestPluginExtension> {
        pitestVersion.set(libs.versionString("pitest"))
        targetClasses.set(setOf("$targetPackage.*"))
        // The shared contract suite lives in testFixtures: it is test code, not a target.
        excludedClasses.set(setOf("$targetPackage.contract.*"))
        excludedMethods.set(GENERATED_METHODS)
        avoidCallsTo.set(KOTLIN_RUNTIME_CALLS)
        threads.set(Runtime.getRuntime().availableProcessors().coerceAtMost(4))
        outputFormats.set(setOf("XML", "HTML"))
        timestampedReports.set(false)
        // The gate task decides: no mutants is fine only while there is no production code.
        failWhenNoMutations.set(false)
    }
    registerMutationGate(pitestTask = "pitest", reportPath = "reports/pitest/mutations.xml")
}

/** Android modules: PIT runs on the debug unit tests through the Android fork of the plugin. */
internal fun Project.configureAndroidMutationTesting() {
    val targetPackage = ANDROID_MUTATION_TESTED_MODULES[path] ?: return
    pluginManager.apply("pl.droidsonroids.pitest")
    extensions.configure<AndroidPitestPluginExtension> {
        pitestVersion.set(libs.versionString("pitest"))
        targetClasses.set(setOf("$targetPackage.*"))
        excludedClasses.set(setOf("$targetPackage.di.*"))
        excludedTestClasses.set(SLOW_WIRING_TESTS)
        excludedMethods.set(GENERATED_METHODS)
        avoidCallsTo.set(KOTLIN_RUNTIME_CALLS)
        threads.set(Runtime.getRuntime().availableProcessors().coerceAtMost(4))
        outputFormats.set(setOf("XML", "HTML"))
        timestampedReports.set(false)
        failWhenNoMutations.set(false)
    }
    registerMutationGate(pitestTask = "pitestDebug", reportPath = "reports/pitest/debug/mutations.xml")
}

private fun Project.registerMutationGate(pitestTask: String, reportPath: String) {
    val gate = tasks.register<MutationGateTask>("mutationGate") {
        group = "verification"
        description = "Fails unless PIT ran, produced mutants and (when enforced) killed all of them."
        dependsOn(pitestTask)
        report.set(layout.buildDirectory.file(reportPath))
        productionSources.from(fileTree("src/main") { include("**/*.kt", "**/*.java") })
        enforced.set(MUTATION_GATE_ENFORCED)
    }
    tasks.named("check").configure { dependsOn(gate) }
}

/**
 * Reads PIT's XML report. Every status other than KILLED counts as not killed, including
 * TIMED_OUT (docs/decisions/0001). Once the module has production code, a missing report or
 * zero mutants always fails: a gate that checked nothing proves nothing.
 */
abstract class MutationGateTask : DefaultTask() {
    @get:Internal
    abstract val report: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val productionSources: ConfigurableFileCollection

    @get:Input
    abstract val enforced: Property<Boolean>

    init {
        // Always re-read the report: it is cheap, and a stale pass must never be reused.
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        if (productionSources.isEmpty) {
            logger.lifecycle("Mutation gate: no production code in this module yet, nothing to mutate.")
            return
        }
        val file = report.get().asFile
        if (!file.isFile) throw GradleException("Mutation gate: PIT report missing at $file; PIT did not run.")
        val mutations = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            .getElementsByTagName("mutation")
        if (mutations.length == 0) throw GradleException("Mutation gate: PIT produced no mutants, so it checked nothing.")

        val notKilled = (0 until mutations.length).map { mutations.item(it) }.mapNotNull { node ->
            val status = node.attributes.getNamedItem("status").nodeValue
            if (status == "KILLED") return@mapNotNull null
            fun child(name: String) = node.childNodes.let { kids ->
                (0 until kids.length).map { kids.item(it) }.firstOrNull { it.nodeName == name }?.textContent.orEmpty()
            }
            "  $status  ${child("mutatedClass")}.${child("mutatedMethod")} " +
                "(line ${child("lineNumber")}): ${child("description")}"
        }
        val summary = "Mutation gate: ${mutations.length - notKilled.size}/${mutations.length} mutants killed."
        if (notKilled.isEmpty()) {
            logger.lifecycle(summary)
            return
        }
        val details = "$summary Not killed (a test should fail for each):\n" + notKilled.joinToString("\n")
        if (enforced.get()) throw GradleException(details)
        logger.warn("$details\n(report-only: not failing the build yet)")
    }
}
