import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.getByType
import prova.buildlogic.lib
import prova.buildlogic.libs
import prova.buildlogic.pluginId

/** Adds Jetpack Compose to an Android module. Apply after an Android convention plugin. */
class AndroidComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply(libs.pluginId("kotlin-compose"))
            extensions.getByType<CommonExtension>().buildFeatures.compose = true

            val bom = dependencies.platform(libs.lib("androidx-compose-bom"))
            dependencies.add("implementation", bom)
            dependencies.add("testImplementation", bom)
            dependencies.add("androidTestImplementation", bom)
            dependencies.add("implementation", libs.lib("androidx-compose-ui"))
            dependencies.add("implementation", libs.lib("androidx-compose-ui-graphics"))
            dependencies.add("implementation", libs.lib("androidx-compose-material3"))
            dependencies.add("implementation", libs.lib("androidx-compose-ui-tooling-preview"))
            dependencies.add("debugImplementation", libs.lib("androidx-compose-ui-tooling"))
            dependencies.add("debugImplementation", libs.lib("androidx-compose-ui-test-manifest"))
        }
    }
}
