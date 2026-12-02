package ai.prova.quality

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The agent may edit module build files and sources, but must not use them to lower the bar.
 * Gate configuration lives only in protected files (build-logic/, config/, quality/).
 */
class TamperRulesTest {

    @Test
    fun moduleBuildFiles_doNotConfigureOrLoosenGates() {
        // Includes the root build file: the agent may add plugin declarations there, nothing else.
        val violations = Repo.files("build.gradle.kts")
            .filterNot(Repo::isGateFile)
            .flatMap(Repo::lines)
            .filter { line -> GATE_TAMPERING.any { it.containsMatchIn(line.text.substringBefore("//")) } }
        assertWithMessage(
            "Module build files must not turn off, loosen or reconfigure checks, tasks or other projects. " +
                "If a gate seems wrong, write it in docs/blockers.md",
        ).that(violations).isEmpty()
    }

    @Test
    fun kotlinSuppressions_sayWhy() {
        val violations = Repo.files(".kt").flatMap { file ->
            val lines = Repo.lines(file)
            lines.filterIndexed { index, line ->
                KOTLIN_SUPPRESSION.containsMatchIn(line.text) &&
                    "//" !in line.text.substringAfter("Suppress") &&
                    !(index > 0 && lines[index - 1].text.trimStart().startsWith("//"))
            }
        }
        assertWithMessage("Each @Suppress needs a reason in a // comment on the same line or the line above")
            .that(violations).isEmpty()
    }

    @Test
    fun xmlSuppressions_sayWhy() {
        val violations = Repo.files(".xml").filterNot(Repo::isGateFile).flatMap { file ->
            val lines = Repo.lines(file)
            lines.filterIndexed { index, line ->
                "tools:ignore=" in line.text &&
                    "<!--" !in line.text &&
                    !(index > 0 && "<!--" in lines[index - 1].text)
            }
        }
        assertWithMessage("Each tools:ignore needs a reason in an XML comment on the same line or the line above")
            .that(violations).isEmpty()
    }

    @Test
    fun noBaselineFiles() {
        val baselines = Repo.root.walkTopDown()
            .onEnter { it == Repo.root || it.name !in setOf("build", ".gradle", ".git", ".kotlin", ".claude", "docs") }
            .filter { it.isFile && BASELINE_FILE.matches(it.name) }
            .map(Repo::relative)
            .toList()
        assertWithMessage("Baseline files hide existing findings; fix the findings instead").that(baselines).isEmpty()
    }

    private companion object {
        val KOTLIN_SUPPRESSION = Regex("""@(file:)?Suppress(Lint|Warnings)?\s*\(""")
        val BASELINE_FILE = Regex(".*baseline.*\\.(xml|txt)", RegexOption.IGNORE_CASE)
        val GATE_TAMPERING = listOf(
            Regex("""\b(ignoreFailures|abortOnError|warningsAsErrors|allWarningsAsErrors|suppressWarnings)\b"""),
            Regex("""\b(baseline|checkReleaseBuilds|isCheckDependencies|ignoreTestSources|checkTestSources)\b"""),
            Regex("""\b(is)?[eE]nabled\s*=\s*false"""),
            Regex("""\b(onlyIf|afterEvaluate|beforeEvaluate|rootProject|allprojects|subprojects)\b"""),
            Regex("""\bgradle\s*\.\s*\w"""),
            Regex("""\btasks\s*\.\s*(named|withType|getByName|getByPath|matching|configureEach|all|whenTaskAdded)\b"""),
            Regex("""\b(kover|pitest|detekt|lint)\s*[{.(]"""),
            Regex("""\bapply\s*\(\s*from\b"""),
            Regex("""-(Xsuppress|nowarn)|\bexclude(Tests?|TestsMatching)?\s*\("""),
        )
    }
}
