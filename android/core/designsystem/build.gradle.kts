// Theme, tokens, shared components and fonts (ADR 0034), and every UI contract string. src/generated/ is written by
// `node ui-contract/scripts/android-res.mjs --write` from ui-contract/ (strings.json, l10n/, languages.json, tokens.json) and
// checked in CI (`--check`); edit the sources there, never the generated files (ADR 0033).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.larmu.core.designsystem"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }
    defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    sourceSets {
        named("main") {
            res.directories += "src/generated/res"
            kotlin.directories += "src/generated/kotlin"
        }
    }
}

dependencies {
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
