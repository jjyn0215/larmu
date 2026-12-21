plugins { alias(libs.plugins.kotlin.jvm); alias(libs.plugins.kotlin.serialization); application }
kotlin { jvmToolchain(17) }
application { mainClass.set("app.larmu.server.ApplicationKt"); applicationDefaultJvmArgs = listOf("-Xmx1280m") }
dependencies {
    implementation(project(":shared"))
    implementation(libs.ktor.core); implementation(libs.ktor.netty); implementation(libs.ktor.status.pages)
    implementation(libs.coroutines)
    implementation(libs.exposed.core); implementation(libs.exposed.jdbc)
    implementation(libs.flyway.core); implementation(libs.flyway.postgres)
    implementation(libs.postgres); implementation(libs.hikari); implementation(libs.logback)
    // Firebase Admin Java SDK (PRD 6.1): only Auth (ID token verify, user delete) and FCM are used. Firestore/Storage
    // clients and their gRPC stack are excluded to keep the single-JVM RSS/image small (PRD 6.6 2GB budget).
    implementation(libs.firebase.admin) {
        exclude(group = "com.google.cloud", module = "google-cloud-firestore")
        exclude(group = "com.google.cloud", module = "google-cloud-storage")
    }
    // firebase-admin's default JSON factory is jackson2.JacksonFactory, but its POM leaves this module to the excluded
    // Firestore/Storage clients; without it Firebase mode dies at startup (NoClassDefFoundError, oracle-test3 2026-10-18).
    implementation(libs.google.http.client.jackson2)
    // firebase-admin raises part of Netty to 4.2.18 while Ktor 3.3.0 brings 4.2.4; keep every Netty module on one version.
    implementation(platform("io.netty:netty-bom:4.2.18.Final"))
    // Ktor 3.3.0 brings kotlin-reflect 2.2.10; keep it on the build's Kotlin version like kotlin-stdlib (P11 review).
    constraints { implementation(libs.kotlin.reflect) }
    testImplementation(kotlin("test")); testImplementation(libs.ktor.test); testImplementation(libs.testcontainers.postgres)
    testImplementation(project(":shared:conformance"))
}

// Docker29 rejects docker-java's legacy1.32; select a supported baseline without changing daemon settings.
// The server runs the same shared/fixtures through the common conformance runner on its own classpath.
tasks.test {
    systemProperty("api.version", "1.44")
    maxHeapSize = "1g"
    maxParallelForks = 1
    val fixtures = rootProject.layout.projectDirectory.dir("shared/fixtures")
    inputs.dir(fixtures).withPropertyName("sharedFixtures")
    systemProperty("larmu.fixtures", fixtures.asFile.absolutePath)
    val conformanceManifest = rootProject.layout.projectDirectory.file("shared/conformance/fixture-manifest.json")
    inputs.file(conformanceManifest).withPropertyName("conformanceManifest")
    systemProperty("larmu.conformanceManifest", conformanceManifest.asFile.absolutePath)
    // BoundaryTest inspects the production runtime classpath (not the test one, which has the conformance runner).
    val runtimeJars = configurations.runtimeClasspath
    inputs.files(runtimeJars).withPropertyName("serverRuntimeClasspath")
    jvmArgumentProviders += CommandLineArgumentProvider {
        listOf("-Dlarmu.runtimeClasspath=" + runtimeJars.get().files.joinToString("|") { it.name })
    }
    // ...and the installDist lib/ directory that the runtime image copies (cheap Sync, kept as a test input).
    val distLib = tasks.installDist.map { it.destinationDir.resolve("lib") }
    dependsOn(tasks.installDist)
    inputs.dir(distLib).withPropertyName("installDistLib")
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dlarmu.installDistLib=" + distLib.get().absolutePath) }
    // WebContractTest writes real route answers here for `pnpm -C web test:contract` (generated, not checked in).
    val webContract = layout.buildDirectory.dir("web-contract")
    outputs.dir(webContract).withPropertyName("webContract")
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dlarmu.webContractDir=" + webContract.get().asFile.absolutePath) }
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Parity harness (server-go/parity, docs/server-go-plan.md 3.2): the test runtime classpath in one file, for
// `java -cp "$(cat server/build/parity/classpath.txt)" app.larmu.server.ParityServer` (test sources only, never the image).
val parityClasspath by tasks.registering {
    val classpath = sourceSets.test.get().runtimeClasspath
    dependsOn(tasks.testClasses)
    inputs.files(classpath).withPropertyName("testRuntimeClasspath")
    val out = layout.buildDirectory.file("parity/classpath.txt")
    outputs.file(out).withPropertyName("classpathFile")
    doLast { out.get().asFile.apply { parentFile.mkdirs(); writeText(classpath.files.joinToString(File.pathSeparator)) } }
}
