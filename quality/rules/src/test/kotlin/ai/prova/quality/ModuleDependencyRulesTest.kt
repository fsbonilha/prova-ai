package ai.prova.quality

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** Module boundaries from design §4.2, checked on every module build file. */
class ModuleDependencyRulesTest {

    private data class Dependency(val from: String, val to: String, val configuration: String, val line: Line) {
        val testOnly: Boolean = TEST_CONFIGURATION.containsMatchIn(configuration)
        val isTestFake: Boolean = testOnly && to == FAKE_PROVIDER
        override fun toString(): String = "$from -> $to ($configuration) at $line"
    }

    private val buildFileLines: List<Line> =
        Repo.files("build.gradle.kts")
            .filterNot { it.parentFile == Repo.root || Repo.relative(it).startsWith("build-logic/") }
            .flatMap(Repo::lines)

    private val dependencies: List<Dependency> = buildFileLines.mapNotNull { line ->
        PROJECT_DEPENDENCY.find(line.text)?.let { match ->
            Dependency(Repo.modulePath(line.file), match.groupValues[2], match.groupValues[1], line)
        }
    }

    @Test
    fun projectDependencies_usePlainModulePaths() {
        // A computed path (string templates, concatenation) would hide a dependency from these rules.
        val unreadable = buildFileLines.filter { "project(" in it.text && PROJECT_DEPENDENCY.find(it.text) == null }
        assertWithMessage("Write project dependencies as project(\":module:path\")").that(unreadable).isEmpty()
    }

    @Test
    fun onlyApp_dependsOnProviderModules() {
        val violations = dependencies.filter {
            it.to.startsWith(PROVIDER_PREFIX) && it.from != APP && !it.isTestFake
        }
        assertWithMessage("Only :app wires provider modules in (tests may use $FAKE_PROVIDER)")
            .that(violations).isEmpty()
    }

    @Test
    fun tryOnApi_dependsOnNoOtherModule() {
        val violations = dependencies.filter { it.from == TRYON_API }
        assertWithMessage("$TRYON_API is the generic contract and depends on no module").that(violations).isEmpty()
    }

    @Test
    fun featureModules_dependOnlyOnTryOnApiAndCore() {
        val violations = dependencies.filter {
            it.from.startsWith(":feature:") && !isApiOrCore(it.to) && !it.isTestFake
        }
        assertWithMessage("Feature modules depend only on $TRYON_API and :core:* (design §4.2)")
            .that(violations).isEmpty()
    }

    @Test
    fun engineAndProviders_dependOnlyOnTryOnApiAndCore() {
        val violations = dependencies.filter {
            (it.from == TRYON_ENGINE || it.from.startsWith(PROVIDER_PREFIX)) && !isApiOrCore(it.to) && !it.isTestFake
        }
        assertWithMessage("The engine and adapters depend only on $TRYON_API and :core:* (design §5)")
            .that(violations).isEmpty()
    }

    @Test
    fun coreModules_dependOnlyOnTryOnApiAndCore() {
        val violations = dependencies.filter { it.from.startsWith(":core:") && !isApiOrCore(it.to) }
        assertWithMessage("Core modules never depend on features, the engine, providers or :app")
            .that(violations).isEmpty()
    }

    @Test
    fun nothing_dependsOnApp() {
        val violations = dependencies.filter { it.to == APP }
        assertWithMessage(":app is the composition root; no module depends on it").that(violations).isEmpty()
    }

    private fun isApiOrCore(module: String) = module == TRYON_API || module.startsWith(":core:")

    private companion object {
        const val APP = ":app"
        const val TRYON_API = ":tryon:api"
        const val TRYON_ENGINE = ":tryon:engine"
        const val PROVIDER_PREFIX = ":tryon:provider-"
        const val FAKE_PROVIDER = ":tryon:provider-fake"
        val PROJECT_DEPENDENCY = Regex("""(\w+)\(\s*(?:testFixtures\(\s*)?project\(\s*"(:[\w:-]+)"\s*\)""")
        val TEST_CONFIGURATION = Regex("^(test|androidTest)", RegexOption.IGNORE_CASE)
    }
}
