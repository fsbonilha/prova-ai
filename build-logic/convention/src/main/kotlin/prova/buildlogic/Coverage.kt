package prova.buildlogic

import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * Modules whose branch coverage is a gate. These hold the try-on logic and the security and
 * storage rules (design §4–§7). UI, ML wrappers, features and :app are covered by screenshot
 * and instrumented tests instead. Adding a module here only ever raises the bar.
 */
private val COVERAGE_GATED_MODULES = setOf(
    ":tryon:api",
    ":tryon:engine",
    ":tryon:provider-fake",
    ":tryon:provider-pixelapi",
    ":core:security",
    ":core:data",
)

/** Minimum branch coverage, in percent, for every gated module. It only ever goes up. */
private const val MIN_BRANCH_COVERAGE_PERCENT = 80

/** Generated code that no hand-written test should have to cover. */
private val GENERATED_CLASSES = listOf(
    "*_Factory", "*_Factory\$*", "*_MembersInjector", "*_HiltModules*", "*Hilt_*",
    "hilt_aggregated_deps.*", "dagger.hilt.internal.*", "*_Impl", "*_Impl\$*",
    "*.BuildConfig", "*ComposableSingletons*",
)

/**
 * Applies Kover. In gated modules, `check` fails when branch coverage of the unit tests is
 * below [MIN_BRANCH_COVERAGE_PERCENT]. [verifyTask] is the Kover task for the tested variant:
 * `koverVerify` for JVM modules, `koverVerifyDebug` for Android modules.
 */
internal fun Project.configureCoverage(verifyTask: String) {
    pluginManager.apply(libs.pluginId("kover"))
    extensions.configure<KoverProjectExtension> {
        // Shared test support (e.g. the provider contract suite in :tryon:api) is test code:
        // it runs in other modules' tests and is not production code of this module.
        currentProject.sources.excludedSourceSets.add("testFixtures")
        reports {
            filters {
                excludes {
                    classes(GENERATED_CLASSES)
                    annotatedBy("dagger.Module", "dagger.hilt.InstallIn", "androidx.compose.ui.tooling.preview.Preview")
                }
            }
            verify {
                rule("Branch coverage of $path") {
                    disabled.set(path !in COVERAGE_GATED_MODULES)
                    minBound(MIN_BRANCH_COVERAGE_PERCENT, CoverageUnit.BRANCH)
                }
            }
        }
    }
    if (path in COVERAGE_GATED_MODULES) {
        tasks.named("check").configure { dependsOn(verifyTask) }
    }
}
