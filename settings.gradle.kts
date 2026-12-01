pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "prova-ai"

// Module layout: docs/design.md §4.2
include(":app")

include(":core:ui")
include(":core:data")
include(":core:ml")
include(":core:security")

include(":tryon:api")
include(":tryon:engine")
include(":tryon:provider-pixelapi")
include(":tryon:provider-fake")

include(":feature:onboarding")
include(":feature:capture")
include(":feature:wardrobe")
include(":feature:tryon")
include(":feature:settings")

// Architecture and anti-tampering rules (gate; see docs/decisions/0001).
include(":quality:rules")
