import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

group = "app.mqttexplorer"
version = "0.1.0"

kotlin { jvmToolchain(25) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.swing)
    implementation(libs.hivemq.client)
    implementation(libs.bcprov)
    implementation(libs.bcpkix)
    implementation(libs.jackson.kotlin)
    implementation(libs.jackson.core)
    implementation(libs.oshi.core)
    implementation(libs.jboss.logging)
    implementation(libs.jboss.logmanager)
    // HiveMQ client (Netty), OSHI and Testcontainers log through slf4j; without a provider slf4j drops it all.
    runtimeOnly(libs.slf4j.jboss.logmanager)

    testImplementation(kotlin("test-junit5"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.params)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.hivemq)
}

tasks.withType<Test>().configureEach {
    systemProperty("java.util.logging.manager", "org.jboss.logmanager.LogManager")
}

tasks.test {
    useJUnitPlatform { excludeTags("integration") }
}

val integrationTest by tasks.registering(Test::class) {
    description = "Runs integration tests against containerized brokers."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("integration") }
    shouldRunAfter(tasks.test)
}

val loadtest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[loadtest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[loadtest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

/** Shared by `run`, the distributables and the app process the load runner starts. */
val appJvmArgs = listOf(
    "-Xmx2g", "-XX:+UseZGC", "-XX:SoftMaxHeapSize=1g", "-XX:TrimNativeHeapInterval=5000", "-XX:MaxDirectMemorySize=512m", "-XX:+ExitOnOutOfMemoryError",
    "-Djava.util.logging.manager=org.jboss.logmanager.LogManager",
)

mapOf("loadNormal" to "normal", "loadBurst" to "retainedBurst", "loadLarge" to "largeMessage", "loadCardinality" to "cardinalityGrowth")
    .forEach { (taskName, scenario) ->
        tasks.register<JavaExec>(taskName) {
            description = "Runs the $scenario load scenario (docs/evidence/README.md)."
            group = "verification"
            classpath = loadtest.runtimeClasspath
            mainClass = "app.mqttexplorer.load.ScenarioRunnerKt"
            workingDir = projectDir
            args(scenario)
            providers.gradleProperty("duration").orNull?.let { args("--duration", it) }
            providers.gradleProperty("broker").orNull?.let { args("--broker", it) }
            providers.gradleProperty("tls").orNull?.let { args("--tls", it) }
            args("--app-jvm-args", appJvmArgs.joinToString(" "))
            // -PappImage runs the packaged app image (bundled runtime, jlink module set) instead of the classpath JVM.
            if (providers.gradleProperty("appImage").isPresent) {
                dependsOn("createDistributable")
                args("--app-image", layout.buildDirectory.dir("compose/binaries/main/app/mqtt-explorer").get().asFile.path)
            }
        }
    }

compose.desktop {
    application {
        mainClass = "app.mqttexplorer.MainKt"
        jvmArgs += appJvmArgs
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi)
            packageName = "mqtt-explorer"
            packageVersion = "0.1.0"
            // From `./gradlew suggestRuntimeModules` (JDK 25: EC crypto lives in java.base, so no jdk.crypto.ec).
            modules("java.instrument", "java.management", "java.naming", "java.prefs", "java.sql", "jdk.unsupported")
        }
    }
}
