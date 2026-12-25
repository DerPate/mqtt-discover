import org.gradle.kotlin.dsl.support.serviceOf
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.net.URI
import java.security.MessageDigest
import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
    alias(libs.plugins.licensee)
    alias(libs.plugins.spotless)
    alias(libs.plugins.detekt)
    alias(libs.plugins.pitest)
}

group = "app.mqttdiscover"

/** The app version, Semantic Versioning 2.0.0 (D17); build info, the jar manifest and artifact names carry it in full. */
val appVersion: String = project.version.toString()
private val semVer = Regex(
    """(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""" +
        """(?:-((?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*)(?:\.(?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?""" +
        """(?:\+([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?""",
)

/**
 * Installers accept only numeric versions (MSI: MAJOR.MINOR.BUILD, MAJOR and MINOR ≤ 255, BUILD ≤ 65535), so they get the
 * version core without pre-release or build metadata; fail here, not on the Windows machine.
 */
val installerVersion: String = run {
    val parts = semVer.matchEntire(appVersion)?.groupValues?.subList(1, 4)?.map(String::toInt)
    require(parts != null) { "version=$appVersion in gradle.properties is not a Semantic Version (MAJOR.MINOR.PATCH[-PRE][+BUILD])" }
    require(parts[0] <= 255 && parts[1] <= 255 && parts[2] <= 65535) {
        "version=$appVersion in gradle.properties: MAJOR, MINOR ≤ 255 and PATCH ≤ 65535 (MSI rule)"
    }
    parts.joinToString(".")
}

fun git(vararg args: String): Provider<String> = providers.exec {
    // Read only: without --no-optional-locks `git status` refreshes the index under .git/index.lock, and a build that is
    // stopped meanwhile leaves the lock behind, blocking every later git command.
    commandLine("git", "--no-optional-locks", *args)
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }

/** Commit of the build, with `-dirty` for uncommitted changes to tracked files; `unknown` outside a git checkout. */
val gitCommit: Provider<String> = git("rev-parse", "HEAD").zip(git("status", "--porcelain", "--untracked-files=no")) { head, status ->
    when {
        !Regex("[0-9a-f]{40}").matches(head) -> "unknown"
        status.isNotEmpty() -> "$head-dirty"
        else -> head
    }
}

/** Commit date (`yyyy-MM-dd`) rather than a build time, so the generated file and the jar stay reproducible. */
val gitCommitDate: Provider<String> = git("log", "-1", "--format=%cs").map { it.ifEmpty { "unknown" } }

val generateBuildInfo = tasks.register<WriteProperties>("generateBuildInfo") {
    description = "Writes app/mqttdiscover/build-info.properties: app version, commit and its date, HiveMQ client version."
    destinationFile = layout.buildDirectory.file("generated/build-info/app/mqttdiscover/build-info.properties")
    property("version", appVersion)
    property("commit", gitCommit)
    property("commitDate", gitCommitDate)
    property("hivemqClientVersion", libs.versions.hivemq.get())
}
sourceSets.main { resources.srcDir(generateBuildInfo.map { layout.buildDirectory.dir("generated/build-info").get() }) }

// Report only: the licenses window lists what the runtime dependencies declare; no license policy gates the build.
licensee { violationAction(app.cash.licensee.ViolationAction.IGNORE) }

val thirdPartyLicenses = tasks.register<Copy>("thirdPartyLicenses") {
    description = "Puts the licensee report of the runtime dependencies into the jar as app/mqttdiscover/third-party-licenses.json."
    from(tasks.named<app.cash.licensee.LicenseeTask>("licensee").flatMap { it.jsonOutput })
    rename { "third-party-licenses.json" }
    into(layout.buildDirectory.dir("generated/licenses/app/mqttdiscover"))
}
sourceSets.main { resources.srcDir(thirdPartyLicenses.map { layout.buildDirectory.dir("generated/licenses").get() }) }

tasks.jar {
    manifest { attributes("Implementation-Title" to "mqtt-discover", "Implementation-Version" to appVersion) }
}

/** JDK for compiling, tests, `run` and the bundled runtime; independent of the JDK that runs Gradle (`JAVA_HOME`). */
val javaVersion = 25

kotlin { jvmToolchain(javaVersion) }

// Formatting (CODING_STANDARDS.md): ktlint reads its rules from .editorconfig; `check` runs spotlessCheck.
spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(libs.versions.ktlint.get())
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint(libs.versions.ktlint.get())
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.swing)
    implementation(libs.hivemq.client)
    implementation(platform(libs.hivemq.client.websocket))
    implementation(libs.bcprov)
    implementation(libs.bcpkix)
    implementation(libs.jackson.kotlin)
    implementation(libs.jackson.core)
    implementation(libs.java.diff.utils)
    implementation(libs.oshi.core)
    implementation(libs.reveal.core)
    // Windows dark title bar (DwmSetWindowAttribute).
    implementation(libs.jna.platform)
    implementation(libs.jboss.logging)
    implementation(libs.jboss.logmanager)
    // HiveMQ client (Netty), OSHI and Testcontainers log through slf4j; without a provider slf4j drops it all.
    runtimeOnly(libs.slf4j.jboss.logmanager)

    testImplementation(kotlin("test-junit5"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.params)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.hivemq)
    // Filters mutants in code the Kotlin compiler generates (null checks, inline stdlib, coroutines, when tables).
    pitest(libs.pitest.kotlin)
}

tasks.withType<Test>().configureEach {
    systemProperty("java.util.logging.manager", "org.jboss.logmanager.LogManager")
    systemProperty("expected.app.version", project.version.toString())
    systemProperty("expected.hivemq.version", libs.versions.hivemq.get())
    // Scales the wall-clock budgets in tests (PerfBudget) on slower machines: -PperfBudgetFactor=10.
    systemProperty("perf.budgetFactor", providers.gradleProperty("perfBudgetFactor").getOrElse("1"))
}

tasks.test {
    useJUnitPlatform { excludeTags("integration") }
    // CI shows only the console: print a failure's message, causes and stack, not just the exception's class.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}

tasks.register<Test>("integrationTest") {
    description = "Runs integration tests against containerized brokers."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("integration") }
    shouldRunAfter(tasks.test)
    // A broker reply that never comes must fail the test, not hang the run (the slowest test takes about 75 s).
    // SEPARATE_THREAD also ends tests that ignore interrupts; the task timeout is the last resort.
    systemProperty("junit.jupiter.execution.timeout.default", "3m")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "SEPARATE_THREAD")
    timeout = Duration.ofMinutes(20)
}

// Mutation testing (D52): `./gradlew pitest` mutates production classes and runs the unit tests against each mutant.
// Not part of `check`: run it on demand for the packages you are working on, the scheduled OneDev job runs all of them.
// -PpitestPackages=payload,profiles picks packages; the default is every package without Compose UI code.
// Reports land in build/reports/pitest (index.html, mutations.xml).
val pitestPackages = providers.gradleProperty("pitestPackages").map { it.split(',').map(String::trim) }.getOrElse(
    listOf(
        "compare", "core", "diag", "export", "mqtt", "payload", "profiles",
        "publisher", "runtime", "tls", "tour", "update", "workspace",
    ),
)
pitest {
    pitestVersion = libs.versions.pitest.core.get()
    junit5PluginVersion = libs.versions.pitest.junit5.get()
    targetClasses = pitestPackages.map { "app.mqttdiscover.$it.*" }
    // Every unit test outside the Compose UI counts, so code exercised from another package's tests isn't reported as
    // untested. UI tests are left out: each mutant would rerun them, and a hanging mutant restarts the test JVM and
    // Compose with it (a payload run with them took 16 minutes instead of 7, with memory errors).
    targetTests = listOf("app.mqttdiscover.*")
    excludedTestClasses = listOf("app.mqttdiscover.ui.*")
    excludedGroups = listOf("integration")
    threads = providers.gradleProperty("pitestThreads").map(String::toInt).getOrElse(4)
    outputFormats = listOf("HTML", "XML")
    timestampedReports = false
    // PIT runs tests in its own JVMs and doesn't inherit the `test` task's system properties.
    // Mutation runs are slower, so wall-clock budgets (PerfBudget) get generous headroom.
    // Heaps are fixed so the scheduled OneDev job fits its 2 GB next to Gradle (two test JVMs, -PpitestThreads=2).
    mainProcessJvmArgs = listOf("-Xmx256m")
    jvmArgs = listOf(
        "-Xmx512m",
        "-Djava.util.logging.manager=org.jboss.logmanager.LogManager",
        "-Dperf.budgetFactor=10",
        "-Dexpected.app.version=${project.version}",
        "-Dexpected.hivemq.version=${libs.versions.hivemq.get()}",
    )
}

val loadtest: SourceSet = sourceSets.create("loadtest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[loadtest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[loadtest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

val loadtestTestSources = sourceSets.create("loadtestTest") {
    compileClasspath += loadtest.output + sourceSets.main.get().output
    runtimeClasspath += loadtest.output + sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[loadtestTestSources.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[loadtestTestSources.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
val loadtestTest = tasks.register<Test>("loadtestTest") {
    description = "Tests the load runner without launching an application or broker."
    group = "verification"
    testClassesDirs = loadtestTestSources.output.classesDirs
    classpath = loadtestTestSources.runtimeClasspath
    useJUnitPlatform()
}
tasks.check { dependsOn(loadtestTest) }

/** Compose Desktop builds only for the OS it runs on, so the build OS is the target OS. */
val buildsOnWindows = System.getProperty("os.name").startsWith("Windows")

/** Shared by `run`, the distributables and the app process the load runner starts. */
val appJvmArgs = listOfNotNull(
    "-Xmx2g",
    "-XX:+UseZGC",
    "-XX:SoftMaxHeapSize=1g",
    // glibc only: on Windows the JVM ignores it and prints "Native heap trim is not supported on this platform".
    "-XX:TrimNativeHeapInterval=5000".takeUnless { buildsOnWindows },
    "-XX:MaxDirectMemorySize=512m",
    "-XX:+ExitOnOutOfMemoryError",
    // Skiko and JNA load native libraries; without this JDK 25 prints a restricted-method warning for each.
    "--enable-native-access=ALL-UNNAMED",
    "-Djava.util.logging.manager=org.jboss.logmanager.LogManager",
)

mapOf(
    "loadNormal" to "normal",
    "loadBurst" to "retainedBurst",
    "loadLarge" to "largeMessage",
    "loadCardinality" to "cardinalityGrowth",
    "loadWorkspaces" to "workspacesMixed",
    "loadWorkspacesNormal" to "workspacesNormal",
)
    .forEach { (taskName, scenario) ->
        tasks.register<JavaExec>(taskName) {
            description = "Runs the $scenario load scenario (docs/evidence/README.md)."
            group = "verification"
            classpath = loadtest.runtimeClasspath
            mainClass = "app.mqttdiscover.load.ScenarioRunnerKt"
            workingDir = projectDir
            args(scenario)
            providers.gradleProperty("duration").orNull?.let { args("--duration", it) }
            providers.gradleProperty("broker").orNull?.let { args("--broker", it) }
            providers.gradleProperty("tls").orNull?.let { args("--tls", it) }
            args("--app-jvm-args", appJvmArgs.joinToString(" "))
            // -PappDir runs the packaged app directory (bundled runtime, jlink module set) instead of the classpath JVM.
            if (providers.gradleProperty("appDir").isPresent) {
                dependsOn("createDistributable")
                args("--app-dir", layout.buildDirectory.dir("compose/binaries/main/app/mqtt-discover").get().asFile.path)
            }
        }
    }

val appVendor = "MQTT Discover"
val appDescription = "MQTT client for exploring HiveMQ brokers"
val windowsIcon = "packaging/windows/mqtt-discover.ico"

compose.desktop {
    application {
        mainClass = "app.mqttdiscover.MainKt"
        // `run`, `createDistributable` and the installers take java, jlink and jpackage from here. Compose defaults to the JDK
        // running Gradle, so with JAVA_HOME on an older JDK `run` failed with UnsupportedClassVersionError and the app
        // directory would have bundled a runtime that cannot load the classes.
        javaHome = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(javaVersion) }
            .get().metadata.installationPath.asFile.absolutePath
        jvmArgs += appJvmArgs
        // Compose runs ProGuard in its "release" tasks (packageReleaseMsi, createReleaseDistributable, …) by default.
        // There are no rules for OSHI, HiveMQ or Netty, so it failed on hundreds of thousands of unresolved references,
        // and shrinking could break their reflection. Off: the release tasks build the same app as createDistributable.
        buildTypes.release.proguard {
            isEnabled = false
        }
        nativeDistributions {
            // DEB and RPM: linuxDeb/linuxRpm below, not Compose's packageDeb/packageRpm.
            targetFormats(TargetFormat.Msi)
            packageName = "mqtt-discover"
            packageVersion = installerVersion
            vendor = appVendor
            description = appDescription
            // The MSI itself is built by windowsMsi below; Compose's packageMsi is blocked.
            windows {
                // Without it jpackage uses the Compose logo for the exe, the shortcuts and Add/Remove Programs.
                iconFile = project.file(windowsIcon)
            }
            // The app directory's lib/mqtt-discover.png, which the DEB and RPM menu entries use.
            linux { iconFile = project.file("packaging/linux/icons/mqtt-discover.png") }
            // From `./gradlew suggestRuntimeModules` (JDK 25: EC crypto lives in java.base, so no jdk.crypto.ec).
            modules("java.instrument", "java.management", "java.naming", "java.net.http", "java.prefs", "java.sql", "jdk.unsupported")
        }
    }
}

// The window and taskbar icon at runtime; Compose shows its own logo when the Window has none.
tasks.processResources {
    from("packaging/linux/icons/mqtt-discover.png") { into("icons") }
}

/** App jar plus runtime classpath, the input for packaging routes that do not use the Compose wrapper (plain jpackage, the Arch package). */
val stageJars = tasks.register<Sync>("stageJars") {
    description = "Copies the app jar and its runtime dependencies to build/package/jars."
    group = "distribution"
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("package/jars"))
}

val archJvmArgs = appJvmArgs + "-Dskiko.library.path=/usr/lib/mqtt-discover"

val archLauncher = tasks.register("archLauncher") {
    description = "Writes the /usr/bin launcher for the Arch Linux package."
    val launcher = layout.buildDirectory.file("package/arch-launcher/mqtt-discover")
    outputs.file(launcher)
    inputs.property("jvmArgs", archJvmArgs)
    doLast {
        launcher.get().asFile.writeText(
            """
            |#!/bin/sh
            |# Generated by ./gradlew stageArch from appJvmArgs in build.gradle.kts.
            |java=/usr/bin/java
            |# archlinux-java may point /usr/bin/java at a runtime older than 25; then take the newest installed one.
            |major=${'$'}(sed -n 's/^JAVA_VERSION="\([0-9]*\).*/\1/p' /usr/lib/jvm/default-runtime/release 2>/dev/null)
            |if [ "${'$'}{major:-0}" -lt 25 ]; then
            |    for dir in ${'$'}(ls -d /usr/lib/jvm/java-*-openjdk 2>/dev/null | sort -t- -k2 -n -r); do
            |        n=${'$'}{dir#/usr/lib/jvm/java-}; n=${'$'}{n%%-*}
            |        if [ "${'$'}n" -ge 25 ] && [ -x "${'$'}dir/bin/java" ]; then java=${'$'}dir/bin/java; break; fi
            |    done
            |fi
            |exec "${'$'}java" ${archJvmArgs.joinToString(" ")} -cp '/usr/share/java/mqtt-discover/*' app.mqttdiscover.MainKt "${'$'}@"
            |
            """.trimMargin(),
        )
    }
}

/**
 * Input for packaging/arch/PKGBUILD: jars for /usr/share/java/mqtt-discover, Skiko's native library for
 * /usr/lib/mqtt-discover (so it is not unpacked into each user's ~/.skiko), and the launcher from [archLauncher].
 */
val stageArch = tasks.register<Sync>("stageArch") {
    description = "Stages jars, native library and launcher for the Arch Linux package in build/package/arch."
    group = "distribution"
    val skikoRuntime = configurations.runtimeClasspath.map { cp -> cp.filter { it.name.startsWith("skiko-awt-runtime-linux-") } }
    into(layout.buildDirectory.dir("package/arch"))
    into("jars") { from(stageJars) }
    into("native") { from(skikoRuntime.map { jars -> jars.map { zipTree(it) } }) { include("*.so") } }
    into("bin") { from(archLauncher) { filePermissions { unix("rwxr-xr-x") } } }
}

tasks.register<JavaExec>("workspaceProbe") {
    description = "Measures four workspaces with 25 MB messages, or 100 open/close cycles, in process (task 17)."
    group = "verification"
    classpath = loadtest.runtimeClasspath
    mainClass = "app.mqttdiscover.load.WorkspaceProbeKt"
    workingDir = projectDir
    jvmArgs(appJvmArgs)
    args(providers.gradleProperty("mode").getOrElse("large"))
    providers.gradleProperty("cycles").orNull?.let { args(it) }
    if (providers.gradleProperty("nmt").isPresent) jvmArgs("-XX:NativeMemoryTracking=summary")
}

tasks.register<JavaExec>("viewerProbe") {
    description = "Scrolls the payload viewer off-screen over a 25 MB minified JSON and reports RSS (docs/evidence/memory.md)."
    group = "verification"
    classpath = loadtest.runtimeClasspath
    mainClass = "app.mqttdiscover.load.ViewerScrollProbeKt"
    jvmArgs(appJvmArgs)
    args(providers.gradleProperty("variant").getOrElse("styled"), providers.gradleProperty("frames").getOrElse("6000"))
}

/** The release artifact per OS (D12): the app directory as one archive, named with version, OS and architecture. */
val osTag: String = System.getProperty("os.name").lowercase().let {
    if (it.startsWith("windows")) {
        "windows"
    } else if (it.startsWith("mac")) {
        "macos"
    } else {
        "linux"
    }
}
val archTag: String = System.getProperty("os.arch").let { if (it == "amd64" || it == "x86_64") "x64" else it }

val appDirArchive = if (osTag == "windows") {
    tasks.register<Zip>("appDirArchive")
} else {
    tasks.register<Tar>("appDirArchive") {
        compression = Compression.GZIP
        archiveExtension = "tar.gz"
    }
}
appDirArchive.configure {
    description = "Packs the createDistributable app directory into build/release/mqtt-discover-<version>-<os>-<arch>."
    group = "distribution"
    from(tasks.named("createDistributable"))
    // The archive does not carry the image's executable bits over by itself (launcher, jspawnhelper, runtime bin/).
    eachFile { if (file.canExecute()) permissions { unix("rwxr-xr-x") } }
    from("LICENSE") { into("mqtt-discover") }
    archiveFileName = "mqtt-discover-$appVersion-$osTag-$archTag.${if (osTag == "windows") "zip" else "tar.gz"}"
    destinationDirectory = layout.buildDirectory.dir("release")
}

// DEB and RPM (D16): jpackage packs the createDistributable app directory (bundled runtime) for /opt/mqtt-discover, with a
// menu entry and LICENSE. Not Compose's packageDeb/packageRpm: Compose puts its own --resource-dir after any extra arguments,
// and the templates in packaging/linux/jpackage are needed (dependencies jpackage cannot detect on the Ubuntu-based CI image,
// a menu entry whose failure must not fail the package). Needs dpkg-deb and fakeroot, or rpmbuild.
val jpackageTool: Provider<String> = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(javaVersion) }
    .map { it.metadata.installationPath.file("bin/jpackage").asFile.path }
val linuxPackageTemplates = layout.projectDirectory.dir("packaging/linux/jpackage")

fun registerLinuxPackage(type: String) = tasks.register<Exec>("linux${type.replaceFirstChar(Char::uppercase)}") {
    description = "Builds the $type package from the app directory into build/linux-packages/$type."
    group = "distribution"
    val appImage = tasks.named("createDistributable")
    val out = layout.buildDirectory.dir("linux-packages/$type")
    val appDirPath = layout.buildDirectory.dir("compose/binaries/main/app/mqtt-discover")
    dependsOn(appImage)
    inputs.files(appImage)
    inputs.dir(linuxPackageTemplates)
    inputs.files("LICENSE", "packaging/linux/icons/mqtt-discover.png")
    inputs.property("version", installerVersion)
    outputs.dir(out)
    val tool = jpackageTool
    doFirst {
        delete(out)
        commandLine(
            tool.get(), "--type", type, "--dest", out.get().asFile.path,
            "--app-image", appDirPath.get().asFile.path, "--name", "mqtt-discover",
            "--app-version", installerVersion, "--vendor", appVendor, "--description", appDescription,
            "--license-file", file("LICENSE").path, "--icon", file("packaging/linux/icons/mqtt-discover.png").path,
            "--resource-dir", linuxPackageTemplates.asFile.path,
            "--linux-package-name", "mqtt-discover", "--linux-app-release", "1", "--linux-shortcut",
            "--linux-menu-group", "Development;Network;", "--linux-app-category", "net",
            "--linux-rpm-license-type", "BSD-3-Clause",
        )
    }
}
val linuxDeb = registerLinuxPackage("deb")
val linuxRpm = registerLinuxPackage("rpm")

tasks.register<Copy>("linuxPackages") {
    description = "Builds the DEB and RPM and copies them to build/release."
    group = "distribution"
    from(linuxDeb) { include("*.deb") }
    from(linuxRpm) { include("*.rpm") }
    into(layout.buildDirectory.dir("release"))
}

// MSI (D16): jpackage packs the createDistributable app directory, like linuxDeb/linuxRpm and for the same reason:
// Compose's packageMsi clears the --resource-dir it is given, and packaging/windows/jpackage holds the WiX template
// overrides that let an upgrade reuse the installed folder without the existing-folder warning (README.md there).
// WiX 3.11 comes from Compose's downloadWix/unzipWix; jpackage finds candle and light on PATH.
if (osTag == "windows") {
    val windowsTemplates = layout.projectDirectory.dir("packaging/windows/jpackage")
    tasks.register<Exec>("windowsMsi") {
        description = "Builds the MSI from the app directory into build/windows-packages/msi."
        group = "distribution"
        val appImage = tasks.named("createDistributable")
        val wix = tasks.named<Copy>("unzipWix")
        val out = layout.buildDirectory.dir("windows-packages/msi")
        val appDirPath = layout.buildDirectory.dir("compose/binaries/main/app/mqtt-discover")
        dependsOn(appImage, wix)
        inputs.files(appImage)
        inputs.dir(windowsTemplates)
        inputs.files(windowsIcon)
        inputs.property("version", installerVersion)
        outputs.dir(out)
        val tool = jpackageTool
        doFirst {
            delete(out)
            environment("PATH", wix.get().destinationDir.path + File.pathSeparator + System.getenv("PATH").orEmpty())
            commandLine(
                tool.get(), "--type", "msi", "--dest", out.get().asFile.path,
                "--app-image", appDirPath.get().asFile.path, "--name", "mqtt-discover",
                "--app-version", installerVersion, "--vendor", appVendor, "--description", appDescription,
                "--icon", file(windowsIcon).path, "--resource-dir", windowsTemplates.asFile.path,
                // D16: per-user install, no administrator rights; %LOCALAPPDATA%\mqtt-discover.
                "--win-per-user-install", "--win-dir-chooser", "--win-menu", "--win-menu-group", "MQTT Discover",
                "--win-shortcut",
                // Fixed for the life of the product: Windows upgrades an installed MSI in place only when this matches.
                "--win-upgrade-uuid", "D91ACF02-BF89-4CF2-80CC-6EC85BAF7C4F",
            )
        }
    }
}
// Compose's MSI would come without the template overrides and bring the existing-folder warning back on upgrades.
tasks.matching { it.name == "packageMsi" || it.name == "packageReleaseMsi" }.configureEach {
    doFirst { throw GradleException("Use windowsMsi; see packaging/windows/jpackage/README.md.") }
}

// AppImage (D16 route D): the Compose app directory inside an AppDir, packed as squashfs behind the AppImage type-2
// runtime. Only the pinned runtime is downloaded; it is embedded, not run on the build machine. Needs mksquashfs.
val appImageRuntimeUrl = "https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64"
val appImageRuntimeSha256 = "2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d"

// -PappImageRuntime=<file> takes the runtime from a local copy instead of GitHub (the CI image sets it, so release builds
// need no network); the checksum is checked either way.
val appImageRuntimeLocal: Provider<String> = providers.gradleProperty("appImageRuntime")

val appImageRuntime = tasks.register("appImageRuntime") {
    description = "Downloads the pinned AppImage type-2 runtime (or copies -PappImageRuntime) and checks its SHA-256."
    val out = layout.buildDirectory.file("appimage/runtime-x86_64")
    val local = appImageRuntimeLocal
    inputs.property("sha256", appImageRuntimeSha256)
    outputs.file(out)
    doLast {
        val bytes = local.orNull?.let { File(it).readBytes() }
            ?: URI(appImageRuntimeUrl).toURL().openStream().use { it.readBytes() }
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(actual == appImageRuntimeSha256) { "AppImage runtime checksum mismatch: $actual" }
        out.get().asFile.writeBytes(bytes)
    }
}

val appRunScript = tasks.register("appRunScript") {
    val out = layout.buildDirectory.file("appimage/AppRun")
    outputs.file(out)
    doLast {
        out.get().asFile.writeText(
            """
            |#!/bin/sh
            |here=${'$'}(dirname "${'$'}(readlink -f "${'$'}0")")
            |exec "${'$'}here/mqtt-discover/bin/mqtt-discover" "${'$'}@"
            |
            """.trimMargin(),
        )
    }
}

val appDir = tasks.register<Sync>("appDir") {
    description = "Assembles the AppDir for the AppImage in build/appimage/AppDir."
    into(layout.buildDirectory.dir("appimage/AppDir"))
    // The runtime's legal/ files arrive read-only, so Sync could not overwrite them on the next run.
    doFirst { delete(destinationDir) }
    // createDistributable's output already contains the mqtt-discover/ directory.
    from(tasks.named("createDistributable")) {
        eachFile { if (file.canExecute()) permissions { unix("rwxr-xr-x") } }
    }
    from("LICENSE") { into("mqtt-discover") }
    from(appRunScript) { filePermissions { unix("rwxr-xr-x") } }
    from("packaging/linux/mqtt-discover.desktop")
    from("packaging/linux/icons/mqtt-discover.png")
    from("packaging/linux/icons/mqtt-discover.png") { rename { ".DirIcon" } }
}

tasks.register("appImage") {
    description = "Builds build/release/mqtt-discover-<version>-x86_64.AppImage (Linux x86_64, needs mksquashfs)."
    group = "distribution"
    dependsOn(appDir, appImageRuntime)
    val squashfs = layout.buildDirectory.file("appimage/AppDir.squashfs")
    val out = layout.buildDirectory.file("release/mqtt-discover-$appVersion-x86_64.AppImage")
    val runtimeFile = appImageRuntime.map { layout.buildDirectory.file("appimage/runtime-x86_64").get().asFile }
    val appDirPath = layout.buildDirectory.dir("appimage/AppDir")
    inputs.files(appDir, appImageRuntime)
    outputs.file(out)
    val execOps = project.serviceOf<org.gradle.process.ExecOperations>()
    doLast {
        val sq = squashfs.get().asFile
        execOps.exec {
            // -mem: mksquashfs sizes its cache limit from the host's physical RAM (25 %) and ignores container limits; in a 2 GB
            // CI container it allowed itself 3.9 GB. It used under 300 MB there, but the cap keeps it bounded; 256 MB is plenty.
            commandLine(
                "mksquashfs", appDirPath.get().asFile.path, sq.path,
                "-comp", "zstd", "-root-owned", "-noappend", "-quiet", "-mem", "256M",
            )
        }
        val target = out.get().asFile
        target.parentFile.mkdirs()
        target.outputStream().use { o ->
            runtimeFile.get().inputStream().use { it.copyTo(o) }
            sq.inputStream().use { it.copyTo(o) }
        }
        target.setExecutable(true, false)
        sq.delete()
    }
}

// Static analysis (CODING_STANDARDS.md): defaults plus config/detekt/detekt.yml; the baseline holds findings older than detekt here.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(file("config/detekt/detekt.yml"))
    baseline = file("config/detekt/detekt-baseline.xml")
}
