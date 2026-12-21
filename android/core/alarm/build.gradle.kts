// The alarm core (R2, ADR 0016, ADR 0034): AlarmManager scheduling, receivers, the ringing foreground service and Activity,
// the device-protected copy, boot and time-change recovery, WorkManager reconcile.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.larmu.core.alarm"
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
    implementation(project(":core:data"))
}
