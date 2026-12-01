// Architecture and anti-tampering rules, run as unit tests by `check` (docs/decisions/0001).
// This module is a gate: the agent may not edit anything under quality/.
plugins {
    alias(libs.plugins.prova.jvm.library)
}

tasks.test {
    systemProperty("prova.rootDir", rootDir.absolutePath)
    // The rules read files from the whole repository, so they must run every time.
    outputs.upToDateWhen { false }
}
