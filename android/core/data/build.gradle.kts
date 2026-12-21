// Room (ledger, outbox), DataStore, the Retrofit API, repositories and the import of the old app's data (R2·R3·R5, ADR 0034).
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.larmu.core.data"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }
    defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core:logic"))
}
