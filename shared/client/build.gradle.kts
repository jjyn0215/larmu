import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget

// P9 API client, the single one for Android and Desktop (docs/m4-m5-plan.md P9): ktor-client + shared protocol only — no local
// storage (the outbox is reached through a port), no UI, never a server dependency (server BoundaryTest).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
if (enableAndroid) apply(plugin = "com.android.kotlin.multiplatform.library")
kotlin {
    jvmToolchain(17)
    jvm()
    if (enableAndroid) extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") { namespace = "app.larmu.client"; compileSdk = 37; minSdk = 29 }
    if (providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) { iosArm64(); iosSimulatorArm64() }
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies { api(project(":shared")); api(libs.ktor.client.core); implementation(libs.coroutines) }
        commonTest.dependencies { implementation(kotlin("test")); implementation(libs.ktor.client.mock); implementation(libs.coroutines.test) }
    }
}
