# syntax=docker/dockerfile:1
# Image for the CI job and the Release job's tar.gz/AppImage/DEB/RPM step (.onedev-buildspec.yml), pushed to the OneDev
# built-in registry by the "CI image" job. Build context is the repository root:
#   docker build -f packaging/ci/jdk/Dockerfile -t <server>/mqtt-discover/ci:jdk25-4 .
# Bump the tag in the buildspec whenever this file changes.
#
# Temurin, not a distribution JDK: the tar.gz and the AppImage bundle this JDK as their runtime, and Temurin is built
# against an old glibc, so the bundled runtime also starts on older distributions. No Alpine (musl) and no distroless
# (JRE only, no shell): the build needs jlink and jpackage.
FROM eclipse-temurin:25-jdk

# git: build info and the -dirty marker. squashfs-tools: mksquashfs for the AppImage. fakeroot (dpkg-deb is in the
# base image) and rpm (rpmbuild): jpackage for the DEB and RPM. procps: pkill between build phases. libgl1, libx11-6, libfontconfig1: Skiko, for the Compose UI tests.
# curl, jq: attach the release artifacts to the GitHub mirror's release (packaging/ci/github-release.sh).
RUN apt-get update \
    && apt-get install -y --no-install-recommends git squashfs-tools fakeroot rpm procps libgl1 libx11-6 libfontconfig1 \
       curl jq ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && git config --system --add safe.directory '*'

ENV LANG=C.UTF-8 \
    GRADLE_USER_HOME=/opt/gradle-home \
    ORG_GRADLE_PROJECT_appImageRuntime=/opt/appimage/runtime-x86_64

# The AppImage runtime pinned in build.gradle.kts (appImageRuntimeUrl, appImageRuntimeSha256); keep both in sync.
ADD --checksum=sha256:2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d \
    https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64 /opt/appimage/runtime-x86_64

# Warm the Gradle home with everything a CI job resolves (Gradle itself, plugins, dependencies, Kotlin compiler,
# detekt, ktlint, PIT for the mutation testing job), using the same phases and memory settings as the jobs; then drop sources and outputs.
COPY . /tmp/src
RUN cd /tmp/src \
    && G="./gradlew --no-daemon --console=plain --max-workers=2" \
    && $G classes testClasses \
    && { pkill -f KotlinCompileDaemon || true; } \
    && $G test --tests 'app.mqttdiscover.core.PayloadTest' \
    && $G detekt spotlessCheck \
    && $G pitest -PpitestPackages=update -PpitestThreads=2 \
    && $G appDirArchive appImage linuxPackages \
    && cd / && rm -rf /tmp/src "$GRADLE_USER_HOME/daemon" "$GRADLE_USER_HOME/.tmp" /root/.kotlin
