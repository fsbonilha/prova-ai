import org.gradle.api.Plugin
import org.gradle.api.Project
import prova.buildlogic.lib
import prova.buildlogic.libs
import prova.buildlogic.pluginId

/** Adds Hilt (with KSP) to an Android module. Apply after an Android convention plugin. */
class HiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply(libs.pluginId("ksp"))
            pluginManager.apply(libs.pluginId("hilt"))
            dependencies.add("implementation", libs.lib("hilt-android"))
            dependencies.add("ksp", libs.lib("hilt-compiler"))
        }
    }
}
