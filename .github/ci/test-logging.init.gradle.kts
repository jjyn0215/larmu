// CI only (.github/actions/gradle copies it to ~/.gradle/init.d): a failed test prints its message, causes and stack in the job
// log, where tools/ci-status.sh shows it (Gradle's default is one line, "AssertionError at File.kt:238").
allprojects {
    tasks.withType(Test::class.java).configureEach {
        testLogging {
            events(org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED)
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}
