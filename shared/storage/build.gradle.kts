plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.sqldelight)
}
val enableAndroid = providers.gradleProperty("enableAndroid").getOrElse("true").toBoolean()
if (enableAndroid) apply(plugin = "com.android.library")
kotlin {
    jvm() 
    if (enableAndroid) androidTarget()
    if (providers.gradleProperty("enableIos").getOrElse("false").toBoolean()) { iosArm64(); iosSimulatorArm64() }
    jvmToolchain(17)
    sourceSets.commonMain.dependencies { api(project(":shared")); implementation(libs.sqldelight.runtime) }
    sourceSets.jvmTest.dependencies { implementation(kotlin("test")); implementation(libs.sqldelight.sqlite.driver) }
}
if (enableAndroid) extensions.configure<com.android.build.gradle.LibraryExtension> { namespace = "app.larmu.storage"; compileSdk = 35; defaultConfig { minSdk = 29 } }
// Schema version = number of .sqm migrations + 1 (v1 = M0 reservation_ledger, v2 = M1 ledger, v3 = M2 engine, v4 = P8 drafts/grants/revocations,
// v5 = queued revokes read from the outbox only, server-confirmed device receiving/sharing, v6 = refused revocations release the session revoke).
sqldelight { databases { create("AlarmDatabase") { packageName.set("app.larmu.storage") } } }
