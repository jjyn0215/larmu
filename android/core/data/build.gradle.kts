import groovy.json.JsonSlurper

// Room (the ledger; the outbox in R3), DataStore, the Retrofit API, repositories and the import of the old app's data
// (R2·R3·R5, ADR 0034). R2: the local alarms and this device's occurrence ledger and OS reservations. R3-1: the account
// (session store, sign-in, the API client; ADR 0043).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

android {
    namespace = "app.larmu.core.data"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        // An enrollment agrees to the policy versions in force: docs/legal/effective.json, the one source the web reads too.
        val effective = policyVersions()
        buildConfigField("String", "TERMS_VERSION", "\"${effective.getValue("terms")}\"")
        buildConfigField("String", "PRIVACY_VERSION", "\"${effective.getValue("privacy")}\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // MigrationTestHelper reads the exported schemas as assets (`<database class>/<version>.json`): the host tests' only.
    sourceSets {
        named("test") {
            assets.directories += "schemas"
        }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1536m"
                it.maxParallelForks = 1
                // The account contract tests (ADR 0043) run against the server at -PlarmuContractBaseUrl (CI `android contract
                // (go)`), skipped without it. A system property is a task input: a run with the server is never one from cache.
                providers.gradleProperty("larmuContractBaseUrl").orNull?.let { url -> it.systemProperty("larmu.contract.baseUrl", url) }
                // R3-2's 410 test: an executable that runs its stdin with psql in that stack's database (the CI script writes it).
                providers.gradleProperty("larmuContractSql").orNull?.let { path -> it.systemProperty("larmu.contract.sql", path) }
            }
        }
    }
}

// The exported schemas (schemas/<database class>/<version>.json) are reviewed with every change; MigrationTestHelper checks
// each migration against them (LarmuDatabaseMigrationTest).
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(project(":core:logic"))
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.kotlinx.coroutines.test)
}

/** docs/legal/effective.json (`terms`, `privacy`), checked for the server's policy-version shape. */
fun policyVersions(): Map<String, String> {
    val file = rootDir.resolve("../docs/legal/effective.json")
    @Suppress("UNCHECKED_CAST")
    val json = JsonSlurper().parse(file) as Map<String, Any?>
    return listOf("terms", "privacy").associateWith { key ->
        val value = json[key] as? String
        check(value != null && Regex("^[A-Za-z0-9._+-]{1,32}$").matches(value)) { "$file: $key is not a policy version" }
        value
    }
}
