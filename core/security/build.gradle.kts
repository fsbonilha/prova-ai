// Android Keystore, encryption and the SecretStore (design §7.1, §7.3).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.core.security"
}
