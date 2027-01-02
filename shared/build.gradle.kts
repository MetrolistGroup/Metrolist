@file:Suppress("UnstableApiUsage")

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.jvm.tasks.Jar
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest
import java.io.File
import java.io.OutputStream
import java.net.URI
import java.util.Base64
import java.util.Locale
import java.util.Properties
import java.util.zip.ZipFile
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.ksp)
}

compose {
    dependencyCompatibility {
        exclude("io.coil-kt.coil3")
    }
}

composeCompiler {
    includeTraceMarkers.set(false)
}

configurations.matching { it.name.startsWith("desktop") }.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-reflect")
}

// Adoptium publishes no Windows ARM64 JDK 25; Microsoft's OpenJDK build is the one available there.
val jdkVendor =
    if (System.getProperty("os.name").startsWith("Windows") && System.getProperty("os.arch") == "aarch64") {
        JvmVendorSpec.MICROSOFT
    } else {
        JvmVendorSpec.ADOPTIUM
    }

val ffmpegVersion = "8.1.2-1.5.14"
val cachedFfmpegJar = providers.environmentVariable("METROLIST_FFMPEG_JAR").orNull?.let(::File)
val isCi = providers.environmentVariable("CI").orNull == "true"
val useBytedecoFfmpeg = cachedFfmpegJar == null && !isCi
val javacppPlatform =
    System.getProperty("org.bytedeco.javacpp.platform") ?: run {
        val osName = System.getProperty("os.name").lowercase()
        val osArch =
            providers
                .gradleProperty("metrolist.desktop.arch")
                .orElse(System.getProperty("os.arch"))
                .get()
                .lowercase()
        when {
            osName.contains("mac") -> if (osArch == "aarch64" || osArch == "arm64") "macosx-arm64" else "macosx-x86_64"
            osName.contains("win") -> if (osArch == "aarch64" || osArch == "arm64") "windows-arm64" else "windows-x86_64"
            else -> if (osArch == "aarch64" || osArch == "arm64") "linux-arm64" else "linux-x86_64"
        }
    }
val ffmpegNativeSource = configurations.create("ffmpegNativeSource") { isTransitive = false }
// Bytedeco publishes no windows-arm64 natives; build its JNI libraries from the platform-neutral preset classes instead.
val windowsArm64FfmpegClasspath =
    if (useBytedecoFfmpeg && javacppPlatform == "windows-arm64") {
        configurations.create("windowsArm64FfmpegClasspath") { isTransitive = false }.also {
            dependencies.add(it.name, "org.bytedeco:ffmpeg:$ffmpegVersion")
            dependencies.add(it.name, "org.bytedeco:javacpp:${ffmpegVersion.substringAfter('-')}")
        }
    } else {
        if (useBytedecoFfmpeg) {
            dependencies.add(ffmpegNativeSource.name, "org.bytedeco:ffmpeg:$ffmpegVersion:$javacppPlatform")
        }
        null
    }
val ffmpegNativeSourceJar = ffmpegNativeSource.elements.map { it.single().asFile }

interface ArchiveOps {
    @get:Inject
    val archiveOperations: ArchiveOperations
}
val archiveOps = objects.newInstance<ArchiveOps>().archiveOperations

// BeatWeave publishes its common Kotlin sources but no Apple binaries. Keep the same version on every target.
val iosBeatWeaveSources = configurations.create("iosBeatWeaveSources") { isTransitive = false }
dependencies {
    add(iosBeatWeaveSources.name, "${libs.beatweave.analysis.get()}:sources@jar")
    add(iosBeatWeaveSources.name, "${libs.beatweave.learned.beats.get()}:sources@jar")
}
val unpackIosBeatWeave by tasks.registering(Sync::class) {
    val archives = archiveOps
    from(iosBeatWeaveSources.elements.map { files -> files.map { archives.zipTree(it.asFile) } })
    include("commonMain/**/*.kt")
    into(layout.buildDirectory.dir("generated/beatweave"))
}

val windowsArm64FfmpegNatives =
    windowsArm64FfmpegClasspath?.incoming?.files?.let { classpath ->
        val java =
            extensions.getByType<JavaToolchainService>().launcherFor {
                languageVersion.set(JavaLanguageVersion.of(25))
                vendor.set(jdkVendor)
            }
        tasks.register<Exec>("buildWindowsArm64Ffmpeg") {
            val output = layout.buildDirectory.dir("generated/windows-arm64-ffmpeg")
            inputs.file(rootProject.file("scripts/build_windows_arm64_ffmpeg.ps1")).withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.files(classpath).withNormalizer(ClasspathNormalizer::class.java)
            inputs.property("javaVersion", 25)
            outputs.dir(output)
            // The natives depend only on pinned inputs; the build cache skips about a minute of MSVC work.
            outputs.cacheIf { true }
            // Project-relative arguments keep the cache key independent of the checkout path.
            workingDir(rootProject.projectDir)
            commandLine(
                "powershell",
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                "scripts/build_windows_arm64_ffmpeg.ps1",
                "-Output",
                output
                    .get()
                    .asFile
                    .relativeTo(rootProject.projectDir)
                    .path,
            )
            doFirst {
                environment(
                    "METROLIST_FFMPEG_JAVA",
                    java
                        .get()
                        .executablePath.asFile.absolutePath,
                )
                environment("METROLIST_FFMPEG_CLASSPATH", classpath.asPath)
            }
        }
    }
val desktopFfmpegNatives =
    tasks.register<Jar>("desktopFfmpegNatives") {
        // JavaCPP caches natives by JAR name; keep old cached audio libraries out of the new extraction directory.
        val audioSuffix = if (javacppPlatform.startsWith("linux-")) "-system-audio" else ""
        check(cachedFfmpegJar != null || !isCi) {
            "CI desktop jobs must run the .github/actions/desktop-ffmpeg action before Gradle to set METROLIST_FFMPEG_JAR"
        }
        if (cachedFfmpegJar != null) {
            check(cachedFfmpegJar.isFile) { "METROLIST_FFMPEG_JAR does not point to a file: $cachedFfmpegJar" }
        }
        val cacheSuffix =
            cachedFfmpegJar
                ?.nameWithoutExtension
                ?.substringAfter("ffmpeg-$ffmpegVersion-$javacppPlatform-")
                ?.let {
                    "-minimal-$it"
                }.orEmpty()
        archiveFileName.set("ffmpeg-$ffmpegVersion-$javacppPlatform$cacheSuffix$audioSuffix.jar")
        destinationDirectory.set(layout.buildDirectory.dir("platform-libs"))
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
        manifest.attributes["Multi-Release"] = "true"
        if (cachedFfmpegJar != null) {
            from(archiveOps.zipTree(cachedFfmpegJar)) {
                exclude("META-INF/MANIFEST.MF")
                if (javacppPlatform.startsWith("linux-")) {
                    exclude("**/libasound.so*", "**/libpulse*.so*", "**/libjack*.so*", "**/libpipewire-*.so*", "**/libspa-*.so*")
                }
            }
        } else if (windowsArm64FfmpegNatives != null) {
            from(windowsArm64FfmpegNatives)
        } else {
            from(ffmpegNativeSourceJar.map(archiveOps::zipTree)) {
                exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
                exclude("**/ffmpeg", "**/ffmpeg.exe", "**/ffprobe", "**/ffprobe.exe")
                exclude("META-INF/native-image/**/ffmpeg/**", "META-INF/native-image/**/ffprobe/**")
                if (javacppPlatform.startsWith("linux-")) {
                    // Host ALSA and audio-server libraries must use the host's configuration and plugins.
                    exclude("**/libasound.so*", "**/libpulse*.so*", "**/libjack*.so*", "**/libpipewire-*.so*", "**/libspa-*.so*")
                }
            }
        }
    }

val icu4jSource = configurations.create("icu4jSource") { isTransitive = false }
dependencies.add(icu4jSource.name, "com.ibm.icu:icu4j:79.1")
val icu4jSourceJar = icu4jSource.elements.map { it.single().asFile }
val desktopIcu4j =
    tasks.register<Jar>("desktopIcu4j") {
        // DecimalFormatSymbols reads curr/ during NumberFormat initialization inside RelativeDateTimeFormatter.
        val excludedDataDirs = listOf("brkitr", "coll", "lang", "rbnf", "region", "translit", "unit", "zone")
        val excludedDataFiles =
            listOf("unames.icu", "zoneinfo64.res", "metaZones.res", "uts46.nrm", "confusables*.cfu", "*.spp", "nfkc*.nrm")
        inputs.property("excludedDataDirs", excludedDataDirs)
        inputs.property("excludedDataFiles", excludedDataFiles)
        archiveFileName.set("icu4j-79.1-relative-dates.jar")
        destinationDirectory.set(layout.buildDirectory.dir("platform-libs"))
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
        from(icu4jSourceJar.map(archiveOps::zipTree)) {
            exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
            val data = "com/ibm/icu/impl/data/icudata"
            excludedDataDirs.forEach { exclude("$data/$it/**") }
            excludedDataFiles.forEach { exclude("$data/$it") }
        }
    }

abstract class GenerateRoomMigrationTestSchemas : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val schemaDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val output = outputDirectory.file("com/metrolist/shared/db/HistoricalRoomSchemas.kt").get().asFile
        output.parentFile.mkdirs()
        output.writeText(
            buildString {
                appendLine("package com.metrolist.shared.db")
                appendLine("import kotlin.io.encoding.Base64")
                appendLine("internal fun historicalRoomSchema(version: Int): String = when (version) {")
                schemaDirectory
                    .get()
                    .asFile
                    .listFiles()
                    .orEmpty()
                    .filter { it.extension == "json" }
                    .sortedBy { it.nameWithoutExtension.toInt() }
                    .forEach { schema ->
                        val encoded = Base64.getEncoder().encodeToString(schema.readLines().joinToString("") { it.trim() }.toByteArray())
                        appendLine("${schema.nameWithoutExtension} -> Base64.decode(\"$encoded\").decodeToString()")
                    }
                appendLine("else -> error(\"No exported Room schema for version \" + version)")
                appendLine("}")
            },
        )
    }
}

val generateRoomMigrationTestSchemas =
    tasks.register<GenerateRoomMigrationTestSchemas>("generateRoomMigrationTestSchemas") {
        schemaDirectory.set(layout.projectDirectory.dir("schemas/com.metrolist.shared.db.MusicDatabase"))
        outputDirectory.set(layout.buildDirectory.dir("generated/source/roomMigrationTest/kotlin"))
    }

abstract class GenerateOpusTestFixture : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val fixture: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val destination = outputDirectory.file("com/metrolist/shared/playback/opus/OpusTestFixture.kt").get().asFile
        destination.parentFile.mkdirs()
        val encoded = Base64.getEncoder().encodeToString(fixture.get().asFile.readBytes())
        destination.writeText(
            "package com.metrolist.shared.playback.opus\n" +
                "import kotlin.io.encoding.Base64\n" +
                "internal fun opusWebmFixture(): ByteArray = Base64.decode(\"$encoded\")\n",
        )
    }
}

val generateOpusTestFixture =
    tasks.register<GenerateOpusTestFixture>("generateOpusTestFixture") {
        fixture.set(layout.projectDirectory.file("src/desktopTest/resources/ffmpeg/opus-251.webm"))
        outputDirectory.set(layout.buildDirectory.dir("generated/opusTestFixture"))
    }

tasks.matching { it.name == "lintAnalyzeAndroidHostTest" || it.name == "generateAndroidHostTestLintModel" }.configureEach {
    dependsOn(generateRoomMigrationTestSchemas, generateOpusTestFixture)
}

val appVersion = providers.gradleProperty("appVersion").get()
val innerTubeXVersion = providers.gradleProperty("innerTubeXVersion").get()
val bundledLanguageXmlFactory =
    XMLInputFactory.newInstance().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    }

fun catalogHasEntries(catalog: File): Boolean =
    catalog.inputStream().buffered().use { stream ->
        val reader = bundledLanguageXmlFactory.createXMLStreamReader(stream)
        try {
            while (reader.hasNext()) {
                if (reader.next() == XMLStreamConstants.START_ELEMENT) {
                    val name = reader.localName
                    if (name == "string" || name == "plurals") return true
                }
            }
            false
        } finally {
            reader.close()
        }
    }

val bundledLanguageTags =
    file("src/commonMain/composeResources")
        .listFiles()
        .orEmpty()
        .asSequence()
        .filter { it.isDirectory && it.name.startsWith("values-") && it.name != "values-xml" }
        .filter { directory ->
            val catalog = File(directory, "strings.xml").takeIf(File::isFile) ?: return@filter false
            catalogHasEntries(catalog)
        }.map { directory ->
            val qualifier = directory.name.removePrefix("values-")
            val languageTag =
                if (qualifier.startsWith("b+")) {
                    qualifier.removePrefix("b+").replace('+', '-')
                } else {
                    qualifier.replace(Regex("-r(?=[A-Z]{2}(?:$|-))"), "-")
                }
            Locale.forLanguageTag(languageTag).toLanguageTag()
        }.filter { it.isNotBlank() && it != "und" }
        .distinct()
        .sorted()
        .toList()
        .also { require(it.isNotEmpty()) { "No bundled language resources were found" } }

kotlin {
    android {
        namespace = "com.metrolist.shared"
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        minSdk = 24
        androidResources.enable = true
        lint { ignoreTestSources = true }
        withHostTest {}
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    }

    jvm("desktop") {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.compilerOptions.freeCompilerArgs.add("-Xklib-relative-path-base=$rootDir")
        iosTarget.compilations.getByName("main").cinterops.create("playbackObservation") {
            definitionFile.set(project.file("src/iosMain/cinterop/playbackObservation.def"))
        }
        iosTarget.compilations.getByName("main").cinterops.create("deviceCrypto") {
            definitionFile.set(project.file("src/iosMain/cinterop/deviceCrypto.def"))
        }
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
            freeCompilerArgs += "-Xadd-light-debug=enable"
        }
    }

    // Android compilation accepts any JDK 25: F-Droid builds with Debian's OpenJDK.
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
    applyDefaultHierarchyTemplate()

    sourceSets {
        all {
            languageSettings.optIn("kotlin.RequiresOptIn")
            languageSettings.optIn("kotlin.ExperimentalStdlibApi")
        }
        getByName("commonMain") {
            dependencies {
                implementation("com.github.nyxiereal.glyphmind:glyphmind:0.4.2")
                api("com.github.MetrolistGroup.innertubex:innertubex:$innerTubeXVersion")
                api(libs.runtime)
                api(libs.foundation)
                api(libs.androidx.navigationevent.compose)
                api(libs.material3)
                api(libs.material3.adaptive)
                api(libs.material3.adaptive.navigation.suite)
                api(libs.components.resources)
                implementation(libs.ui.tooling.preview)
                implementation(libs.compose.reorderable)
                implementation(libs.swipe)
                api(libs.markdown.renderer)
                implementation(libs.markdown.renderer.m3)
                implementation(libs.markdown.renderer.coil3)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.client.encoding)
                implementation(libs.ktor.client.websockets)
                implementation(libs.ktor.serialization.json)

                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kaml)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.datetime)

                implementation(libs.datastore)

                implementation(libs.room.runtime)

                implementation(libs.koin.core)

                api(libs.androidx.navigation3.runtime)

                api(libs.multiplatform.settings)
                implementation(libs.multiplatform.settings.datastore)

                implementation(libs.materialKolor)

                api(libs.shimmer)

                implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}") {
                    exclude(group = "org.jetbrains.skiko", module = "skiko")
                }
                implementation("io.coil-kt.coil3:coil-network-core:${libs.versions.coil.get()}")
            }
        }
        getByName("commonTest") {
            kotlin.srcDir(generateRoomMigrationTestSchemas)
            kotlin.srcDir(generateOpusTestFixture)
            dependencies {
                implementation(kotlin("test"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinxCoroutines.get()}")
                implementation(libs.ktor.client.mock)
                implementation(libs.multiplatform.settings.test)
            }
        }
        val jvmSharedTest =
            create("jvmSharedTest") {
                dependsOn(getByName("commonTest"))
            }
        getByName("androidHostTest") {
            dependsOn(jvmSharedTest)
            dependencies {
                implementation(libs.robolectric)
            }
        }
        getByName("androidDeviceTest") {
            dependencies {
                implementation(libs.androidx.test.runner)
            }
        }
        val jvmSharedMain =
            create("jvmSharedMain") {
                kotlin.srcDir("src/mixMain/kotlin")
                dependsOn(getByName("commonMain"))
                dependencies {
                    implementation(project(":listenTogetherProto"))
                    compileOnly(libs.sentry)
                    implementation(libs.ktor.client.logging)
                    implementation(libs.ktor.client.cio)
                    implementation(libs.beatweave.analysis)
                    // Metrolist runs its own model, so BeatWeave's ONNX Runtime and its 28 MB of natives stay out.
                    implementation(
                        libs.beatweave.learned.beats
                            .get()
                            .toString(),
                    ) {
                        exclude(group = "com.microsoft.onnxruntime")
                    }
                    implementation(libs.okhttp)
                    implementation(libs.zxing.core)
                }
            }
        getByName("androidMain") {
            dependsOn(jvmSharedMain)
            dependencies {
                api(libs.androidx.compose.animation)
                api(libs.androidx.compose.foundation)
                api(libs.androidx.compose.material.ripple)
                api(libs.androidx.compose.material3)
                api(libs.androidx.compose.runtime)
                api(libs.androidx.compose.ui)
                implementation(libs.multiplatform.settings.coroutines)
                implementation(libs.androidx.core.ktx)
                implementation(libs.browser)
                api(libs.room.runtime)
                implementation(libs.coil.network.okhttp)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.ktor.server.cio)
                implementation(libs.ktor.server.websockets)
                implementation(libs.timber)

                implementation(libs.media3.exoplayer)
                implementation(libs.media3.common)
                implementation(libs.media3.datasource)
                implementation(libs.media3.okhttp)
                implementation(project(":opusDecoder"))
            }
        }
        // Desktop and iOS both render through Skia.
        val skikoMain =
            create("skikoMain") {
                dependsOn(getByName("commonMain"))
            }
        getByName("desktopMain") {
            dependsOn(jvmSharedMain)
            dependsOn(skikoMain)
            dependencies {
                implementation(libs.compose.desktop)
                implementation(files(desktopIcu4j))
                implementation(libs.room.runtime)
                implementation(libs.sqlite.jdbc)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.ktor.server.cio)
                implementation(libs.ktor.server.websockets)
                implementation(libs.jna)
                implementation(libs.jna.platform)
                implementation(libs.jmdns)
                api("org.bytedeco:ffmpeg:$ffmpegVersion")
                implementation(files(desktopFfmpegNatives))
            }
        }
        getByName("desktopTest") {
            dependsOn(jvmSharedTest)
            dependencies {
                implementation(libs.coil.network.okhttp)
                implementation(libs.junit4)
                implementation(libs.ktor.client.cio)
            }
        }
        getByName("iosMain") {
            kotlin.srcDir("src/mixMain/kotlin")
            kotlin.srcDir(unpackIosBeatWeave)
            dependsOn(skikoMain)
            dependencies {
                implementation("io.coil-kt.coil3:coil-network-ktor3:${libs.versions.coil.get()}") {
                    exclude(group = "org.jetbrains.skiko", module = "skiko")
                }
                implementation(libs.ktor.client.darwin)
                implementation(libs.sqlite.bundled)
                implementation("no.synth:kmp-zip:3.0.0")
            }
        }
    }

    targets.all {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions {
                    freeCompilerArgs.add("-Xexpect-actual-classes")
                }
            }
        }
    }
}

val reflectionFreeTestSuites =
    listOf(
        "*LocalDeviceServerTest",
        "*DeviceConnectManagerIntegrationTest",
        "*ListenTogetherManagerLifecycleTest",
        "*RemoteApiServerTest",
    )

tasks.named<Test>("desktopTest") {
    filter { reflectionFreeTestSuites.forEach(::excludeTestsMatching) }
    systemProperty("metrolist.test.withoutReflection", "true")
    systemProperty("io.ktor.development", "true")
    // Track opt-in flags so cached test environments cannot silently enable or skip LAN tests.
    listOf("METROLIST_MEASURE_DISCOVERY", "METROLIST_TEST_IPV6_DISCOVERY").forEach { flag ->
        val value = providers.environmentVariable(flag).orElse("0")
        inputs.property(flag, value)
        environment(flag, value.get())
    }
}

compose.resources {
    packageOfResClass = "com.metrolist.shared.generated.resources"
    publicResClass = true
}

tasks.matching { it.name == "generateResourceAccessorsForCommonMain" }.configureEach {
    outputs.cacheIf { true }
    // Compose repeats the same qualifier sets and paths for every translated string and emits a
    // distinct `by lazy { ... }` lambda per resource. Pack each (catalogIndex, offset, size) triple
    // into an ASCII VLQ string literal and delegate through shared helpers so Kotlin, D8 and R8 do
    // not compile or desugar thousands of per-string lambdas and integer vararg lists.
    doLast {
        val catalogs = linkedMapOf<String, Int>()
        val aliases = mapOf("in" to "id", "iw" to "he")
        val lazyResource =
            Regex(
                """by\s+lazy\s*\{\s*(StringResource|PluralStringResource)\(\s*"([^"]+)",\s*"([^"]+)",\s*setOf\(\n((?: +ResourceItem\(.+\),\n)+) +\)\s*\)\s*\}""",
            )
        val item = Regex("""ResourceItem\((setOf\(.*\)), ("[^"]+\.cvr"), (\d+), (\d+)\),""")

        fun appendVlq(
            value: Long,
            out: StringBuilder,
        ) {
            require(value >= 0L) { "Negative Compose resource value: $value" }
            var remaining = value
            while (true) {
                var chunk = (remaining and 31L).toInt()
                remaining = remaining ushr 5
                if (remaining != 0L) chunk = chunk or 32
                out.append((if (chunk <= 42) chunk + 48 else chunk + 54).toChar())
                if (remaining == 0L) break
            }
        }

        val sources =
            outputs.files.asFileTree
                .matching { include("**/String*.commonMain.kt", "**/Plurals*.commonMain.kt") }
                .sortedBy { it.name }
        sources.forEach { source ->
            val code = source.readText()
            val compact =
                lazyResource.replace(code) { match ->
                    val type = match.groupValues[1]
                    val id = match.groupValues[2]
                    val key = match.groupValues[3]
                    val prefix = if (type == "StringResource") "string:" else "plurals:"
                    check(id == "$prefix$key") { "Unexpected Compose resource id '$id' for key '$key' in ${source.name}" }
                    val encoded = StringBuilder()
                    match.groupValues[4].trim().lines().forEach { line ->
                        val (qualifiers, path, offsetStr, sizeStr) =
                            requireNotNull(item.matchEntire(line.trim())) { "Unexpected Compose resource in ${source.name}" }
                                .destructured
                        val offset = offsetStr.toLong()
                        val size = sizeStr.toLong()
                        val typed = qualifiers.replaceFirst("setOf(", "setOf<Qualifier>(")

                        fun appendEntry(locale: String) {
                            val index = catalogs.getOrPut("$locale to $path") { catalogs.size }
                            appendVlq(index.toLong(), encoded)
                            appendVlq(offset, encoded)
                            appendVlq(size, encoded)
                        }
                        // The JVM and Apple platforms can use different names for the same locale.
                        val legacy = path.substringAfter("values-").substringBefore('/')
                        val modern = aliases[legacy]
                        if (modern == null) {
                            appendEntry(typed)
                        } else {
                            val alternate = typed.replace("\"$legacy\"", "\"$modern\"")
                            check(alternate != typed) { "Missing language qualifier for $path" }
                            appendEntry(alternate)
                            appendEntry(typed)
                        }
                    }
                    val helper = if (type == "StringResource") "lazyString" else "lazyPlurals"
                    "by $helper(\"$key\", \"$encoded\")"
                }
            check("ResourceItem(" !in compact) { "Unrecognized Compose string accessor in ${source.name}" }
            source.writeText(compact)
        }
        check(catalogs.isNotEmpty()) { "No Compose string catalogs found" }
        val first = sources.first()
        val firstText = first.readText()
        val extraImports =
            buildString {
                appendLine("import org.jetbrains.compose.resources.Qualifier")
                appendLine("import org.jetbrains.compose.resources.ResourceItem")
                if ("import org.jetbrains.compose.resources.StringResource" !in firstText) {
                    appendLine("import org.jetbrains.compose.resources.StringResource")
                }
                if ("import org.jetbrains.compose.resources.PluralStringResource" !in firstText) {
                    appendLine("import org.jetbrains.compose.resources.PluralStringResource")
                }
            }.trimEnd()
        val code =
            firstText.replace(
                "import org.jetbrains.compose.resources.ResourceItem",
                extraImports,
            )
        first.writeText(
            code +
                """

                private val stringCatalogs = arrayOf<Pair<Set<Qualifier>, String>>(
                    ${catalogs.keys.joinToString(",\n                    ")}
                )

                internal fun lazyString(key: String, encoded: String): Lazy<StringResource> =
                    lazy { StringResource("string:${'$'}key", key, stringItems(encoded)) }

                internal fun lazyPlurals(key: String, encoded: String): Lazy<PluralStringResource> =
                    lazy { PluralStringResource("plurals:${'$'}key", key, stringItems(encoded)) }

                internal fun stringItems(encoded: String): Set<ResourceItem> {
                    val items = LinkedHashSet<ResourceItem>()
                    var i = 0
                    val length = encoded.length
                    while (i < length) {
                        var index = 0
                        var shift = 0
                        while (true) {
                            val c = encoded[i++].code
                            val digit = if (c >= 97) c - 54 else c - 48
                            index = index or ((digit and 31) shl shift)
                            if ((digit and 32) == 0) break
                            shift += 5
                        }
                        var offset = 0L
                        shift = 0
                        while (true) {
                            val c = encoded[i++].code
                            val digit = if (c >= 97) c - 54 else c - 48
                            offset = offset or ((digit and 31).toLong() shl shift)
                            if ((digit and 32) == 0) break
                            shift += 5
                        }
                        var size = 0L
                        shift = 0
                        while (true) {
                            val c = encoded[i++].code
                            val digit = if (c >= 97) c - 54 else c - 48
                            size = size or ((digit and 31).toLong() shl shift)
                            if ((digit and 32) == 0) break
                            shift += 5
                        }
                        val (qualifiers, path) = stringCatalogs[index]
                        items.add(ResourceItem(qualifiers, path, offset, size))
                    }
                    return items
                }
                """.trimIndent() + "\n",
        )
    }
}

val localPropertiesFile = rootProject.file("local.properties")
val localProperties = Properties()
if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}

val lastFmPropertiesFile = rootProject.file("lastfm.properties")
val lastFmProperties = Properties()
if (lastFmPropertiesFile.exists()) {
    lastFmPropertiesFile.inputStream().use { lastFmProperties.load(it) }
}
val committedLastFmKey = lastFmProperties.getProperty("LASTFM_API_KEY").orEmpty().trim()
val committedLastFmSecret = lastFmProperties.getProperty("LASTFM_SECRET").orEmpty().trim()

// Shared BuildConfig is generated once. Gradle expands abbreviations and aggregate tasks
// before this callback, so mixed builds use the reproducible values for every target.
val buildsFoss = objects.property<Boolean>()
gradle.taskGraph.whenReady {
    val foss = hasTask(":androidApp:compileFossReleaseKotlin")
    if (foss) {
        require(committedLastFmKey.isNotEmpty() && committedLastFmSecret.isNotEmpty()) {
            "lastfm.properties must define LASTFM_API_KEY and LASTFM_SECRET for the FOSS build"
        }
    }
    buildsFoss.set(foss)
}

val generateBuildConfig =
    tasks.register("generateBuildConfig") {
        val outputDir =
            layout.buildDirectory
                .dir("generated/source/config/main/kotlin")
                .get()
                .asFile

        inputs.files(localPropertiesFile, lastFmPropertiesFile)

        val lastFmKey =
            providers
                .gradleProperty("LASTFM_API_KEY")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LASTFM_API_KEY").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LASTFM_API_KEY").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(committedLastFmKey)
                .get()
                .trim()
        val lastFmSecret =
            providers
                .gradleProperty("LASTFM_SECRET")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LASTFM_SECRET").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LASTFM_SECRET").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(committedLastFmSecret)
                .get()
                .trim()
        val isReleaseTask =
            gradle.startParameter.taskNames.any { name ->
                name.contains("Foss", ignoreCase = true) ||
                    name.contains("Release", ignoreCase = true) ||
                    name.contains("Benchmark", ignoreCase = true) ||
                    (name.contains("package", ignoreCase = true) && !name.contains("Debug", ignoreCase = true)) ||
                    name.contains("Distributable", ignoreCase = true)
            }
        val metrolistDebugProp =
            providers
                .gradleProperty("metrolist.debug")
                .orNull
                ?.toBooleanStrictOrNull()
        val xcodeDebug =
            providers
                .environmentVariable("CONFIGURATION")
                .orNull
                ?.let { !it.equals("Release", ignoreCase = true) }
        val debugValue: Boolean = metrolistDebugProp ?: xcodeDebug ?: !isReleaseTask
        val lyprioBaseUrl =
            providers
                .gradleProperty("LYPRIO_BASE_URL")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LYPRIO_BASE_URL").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LYPRIO_BASE_URL").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(providers.provider { "" })
                .get()
                .trim()
        val lyprioHmacKey =
            providers
                .gradleProperty("LYPRIO_HMAC_KEY")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LYPRIO_HMAC_KEY").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LYPRIO_HMAC_KEY").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(providers.provider { "" })
                .get()
                .trim()
        require(lyprioBaseUrl.isBlank() == lyprioHmacKey.isBlank()) {
            "LYPRIO_BASE_URL and LYPRIO_HMAC_KEY must be configured together"
        }
        if (lyprioBaseUrl.isNotBlank()) {
            val uri = URI(lyprioBaseUrl)
            require(
                !uri.host.isNullOrBlank() &&
                    uri.rawUserInfo == null &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    (
                        (uri.scheme == "https" && (uri.port == -1 || uri.port == 443)) ||
                            (debugValue && uri.scheme == "http")
                    ),
            ) { "LYPRIO_BASE_URL must use HTTPS on port 443; HTTP is allowed only in debug builds" }
            require(Base64.getDecoder().decode(lyprioHmacKey).size == 32) {
                "LYPRIO_HMAC_KEY must be a base64-encoded 32-byte key"
            }
        }
        val sentryDsn =
            providers
                .gradleProperty("SENTRY_DSN")
                .filter { it.isNotBlank() }
                .orElse(providers.environmentVariable("SENTRY_DSN").filter { it.isNotBlank() })
                .orElse(providers.provider { localProperties.getProperty("SENTRY_DSN").orEmpty() })
                .get()
                .trim()
        // The Sentry SDKs throw on a malformed DSN when the app starts. Keep the value out of the build log.
        require(sentryDsn.isEmpty() || sentryDsn.matches(Regex("""https?://\w+(:\w+)?@[\w.-]+(:\d+)?(/[\w.-]+)*/\d+"""))) {
            "SENTRY_DSN is not a valid Sentry DSN"
        }
        inputs.property("lastFmKey", buildsFoss.map { if (it) committedLastFmKey else lastFmKey })
        inputs.property("lastFmSecret", buildsFoss.map { if (it) committedLastFmSecret else lastFmSecret })
        inputs.property("lyprioBaseUrl", buildsFoss.map { if (it) "" else lyprioBaseUrl })
        inputs.property("lyprioHmacKey", buildsFoss.map { if (it) "" else lyprioHmacKey })
        inputs.property("sentryDsn", buildsFoss.map { if (it) "" else sentryDsn })
        inputs.property("appVersion", appVersion)
        inputs.property("bundledLanguageTags", bundledLanguageTags.joinToString(","))

        inputs.property("debug", buildsFoss.map { metrolistDebugProp ?: xcodeDebug ?: (!it && !isReleaseTask) })

        outputs.dir(outputDir)
        outputs.cacheIf { false }

        doLast {
            val configFile = outputDir.resolve("com/metrolist/shared/BuildConfig.kt")
            configFile.parentFile.mkdirs()
            configFile.writeText(
                """
                package com.metrolist.shared

                import kotlin.experimental.ExperimentalObjCRefinement
                import kotlin.native.HiddenFromObjC

                @OptIn(ExperimentalObjCRefinement::class)
                @HiddenFromObjC
                object BuildConfig {
                    const val LASTFM_API_KEY = "${inputs.properties["lastFmKey"]}"
                    const val LASTFM_SECRET = "${inputs.properties["lastFmSecret"]}"
                    const val LYPRIO_BASE_URL = "${inputs.properties["lyprioBaseUrl"]}"
                    const val LYPRIO_HMAC_KEY = "${inputs.properties["lyprioHmacKey"]}"
                    const val SENTRY_DSN = "${inputs.properties["sentryDsn"]}"
                    const val APP_VERSION = "${inputs.properties["appVersion"]}"
                    const val BUNDLED_LANGUAGE_TAGS = "${inputs.properties["bundledLanguageTags"]}"
                    const val DEBUG = ${inputs.properties["debug"]}
                }
                """.trimIndent(),
            )
        }
    }

kotlin {
    sourceSets {
        getByName("commonMain") {
            kotlin.srcDir(generateBuildConfig)
        }
    }
}

dependencies {
    add("androidRuntimeClasspath", libs.ui.tooling)
    add("kspAndroid", libs.room.compiler)
    add("kspDesktop", libs.room.compiler)
    add("kspIosArm64", libs.room.compiler)
    add("kspIosSimulatorArm64", libs.room.compiler)
}

class RoomSchemaArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val schemaDirectory: File,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("room.schemaLocation=${schemaDirectory.path}")
}

ksp {
    arg(RoomSchemaArgProvider(layout.projectDirectory.dir("schemas").asFile))
}

val runLiveLyricsTests =
    providers
        .systemProperty("runLiveLyricsTests")
        .orElse(providers.environmentVariable("RUN_LIVE_LYRICS_TESTS"))
        .orElse("false")

val runLiveInnerTubeClientTests =
    providers
        .systemProperty("runLiveInnerTubeClientTests")
        .orElse(providers.environmentVariable("RUN_LIVE_INNERTUBE_CLIENT_TESTS"))
        .orElse("false")

val runLiveInnerTubeClientBenchmarks =
    providers
        .systemProperty("runLiveInnerTubeClientBenchmarks")
        .orElse(providers.environmentVariable("RUN_LIVE_INNERTUBE_CLIENT_BENCHMARKS"))
        .orElse("false")

val runLiveSignedOutPlaybackMatrix =
    providers
        .systemProperty("runLiveSignedOutPlaybackMatrix")
        .orElse(providers.environmentVariable("RUN_LIVE_SIGNED_OUT_PLAYBACK_MATRIX"))
        .orElse("false")

val runLiveInnerTubePlaybackMatrix =
    providers
        .systemProperty("runLiveInnerTubePlaybackMatrix")
        .orElse(providers.environmentVariable("RUN_LIVE_INNERTUBE_PLAYBACK_MATRIX"))
        .orElse("false")

val innerTubeSignedOut =
    providers
        .systemProperty("innerTubeSignedOut")
        .orElse(providers.environmentVariable("INNERTUBE_SIGNED_OUT"))
        .orElse(providers.provider { localProperties.getProperty("innerTubeSignedOut").orEmpty() }.filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("INNERTUBE_SIGNED_OUT").orEmpty() }.filter { it.isNotBlank() })
        .orElse("false")

val failLiveInnerTubeClientFailures =
    providers
        .systemProperty("failLiveInnerTubeClientFailures")
        .orElse(providers.environmentVariable("FAIL_LIVE_INNERTUBE_CLIENT_FAILURES"))
        .orElse("false")

val localInnerTubeBenchmarkIterations =
    providers
        .provider { localProperties.getProperty("innerTubeBenchmarkIterations").orEmpty() }
        .filter { it.isNotBlank() }
val localInnerTubeBenchmarkIterationsUpper =
    providers
        .provider { localProperties.getProperty("INNERTUBE_BENCHMARK_ITERATIONS").orEmpty() }
        .filter { it.isNotBlank() }

val innerTubeBenchmarkIterations =
    providers
        .systemProperty("innerTubeBenchmarkIterations")
        .filter { it.isNotBlank() }
        .orElse(providers.gradleProperty("innerTubeBenchmarkIterations").filter { it.isNotBlank() })
        .orElse(providers.environmentVariable("INNERTUBE_BENCHMARK_ITERATIONS").filter { it.isNotBlank() })
        .orElse(localInnerTubeBenchmarkIterations)
        .orElse(localInnerTubeBenchmarkIterationsUpper)
        .orElse("3")

val innerTubeStreamDelaySeconds =
    providers
        .systemProperty("innerTubeStreamDelaySeconds")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_STREAM_DELAY_SECONDS").filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("innerTubeStreamDelaySeconds").orEmpty() }.filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("INNERTUBE_STREAM_DELAY_SECONDS").orEmpty() }.filter { it.isNotBlank() })
        .orElse("10")

val innerTubeGroupDelaySeconds =
    providers
        .systemProperty("innerTubeGroupDelaySeconds")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_GROUP_DELAY_SECONDS").filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("innerTubeGroupDelaySeconds").orEmpty() }.filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("INNERTUBE_GROUP_DELAY_SECONDS").orEmpty() }.filter { it.isNotBlank() })
        .orElse("20")

val innerTubePlaybackCaseDelaySeconds =
    providers
        .systemProperty("innerTubePlaybackCaseDelaySeconds")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_PLAYBACK_CASE_DELAY_SECONDS").filter { it.isNotBlank() })
        .orElse(
            providers
                .provider { localProperties.getProperty("innerTubePlaybackCaseDelaySeconds").orEmpty() }
                .filter { it.isNotBlank() },
        ).orElse(
            providers
                .provider { localProperties.getProperty("INNERTUBE_PLAYBACK_CASE_DELAY_SECONDS").orEmpty() }
                .filter { it.isNotBlank() },
        ).orElse("20")

val innerTubePlaybackUrls =
    providers
        .systemProperty("innerTubePlaybackUrls")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_PLAYBACK_URLS").filter { it.isNotBlank() })
        .orElse("")

val innerTubePlaybackClientFilter =
    providers
        .systemProperty("innerTubePlaybackClientFilter")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_PLAYBACK_CLIENT_FILTER").filter { it.isNotBlank() })
        .orElse("")

val innerTubePlaybackStreamOrdinalFilter =
    providers
        .systemProperty("innerTubePlaybackStreamOrdinalFilter")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_PLAYBACK_STREAM_ORDINAL_FILTER").filter { it.isNotBlank() })
        .orElse("")

val innerTubeClientFilter =
    providers
        .systemProperty("innerTubeClientFilter")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_CLIENT_FILTER").filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("innerTubeClientFilter").orEmpty() }.filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("INNERTUBE_CLIENT_FILTER").orEmpty() }.filter { it.isNotBlank() })
        .orElse("")

val innerTubeContentTypeFilter =
    providers
        .systemProperty("innerTubeContentTypeFilter")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_CONTENT_TYPE_FILTER").filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("innerTubeContentTypeFilter").orEmpty() }.filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("INNERTUBE_CONTENT_TYPE_FILTER").orEmpty() }.filter { it.isNotBlank() })
        .orElse("")

val innerTubeStreamOrdinalFilter =
    providers
        .systemProperty("innerTubeStreamOrdinalFilter")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("INNERTUBE_STREAM_ORDINAL_FILTER").filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("innerTubeStreamOrdinalFilter").orEmpty() }.filter { it.isNotBlank() })
        .orElse(providers.provider { localProperties.getProperty("INNERTUBE_STREAM_ORDINAL_FILTER").orEmpty() }.filter { it.isNotBlank() })
        .orElse("")

val sabrVideoId = providers.systemProperty("sabrVideoId").orElse("")
val sabrUsePlaybackClock = providers.systemProperty("sabrUsePlaybackClock").orElse("true")
val runLiveDesktopSabrPlaybackTest = providers.systemProperty("runLiveDesktopSabrPlaybackTest").orElse("false")
val signedOutProbeVideoId =
    providers
        .systemProperty("signedOutProbeVideoId")
        .orElse(providers.environmentVariable("SIGNED_OUT_PROBE_VIDEO_ID"))
        .orElse("")

val javaToolchainService = extensions.getByType<JavaToolchainService>()

tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    // AVFoundation needs the media services of a booted simulator.
    standalone.set(false)
    testLogging.exceptionFormat = TestExceptionFormat.FULL
}

tasks.withType<Test>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
    val androidHostTest = name == "testAndroidHostTest"
    javaLauncher.set(
        javaToolchainService.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
            if (!androidHostTest) vendor.set(jdkVendor)
        },
    )
    inputs.property("runLiveLyricsTests", runLiveLyricsTests)
    inputs.property("runLiveAppleMusicTests", providers.environmentVariable("RUN_LIVE_APPLE_MUSIC_TESTS").orElse("false"))
    inputs.property("appleMusicTestCountry", providers.environmentVariable("APPLE_MUSIC_TEST_COUNTRY").orElse(""))
    inputs.property("appleMusicTestLanguage", providers.environmentVariable("APPLE_MUSIC_TEST_LANGUAGE").orElse(""))
    inputs.property("runLiveInnerTubeClientTests", runLiveInnerTubeClientTests)
    inputs.property("runLiveInnerTubeClientBenchmarks", runLiveInnerTubeClientBenchmarks)
    inputs.property("runLiveSignedOutPlaybackMatrix", runLiveSignedOutPlaybackMatrix)
    inputs.property("runLiveInnerTubePlaybackMatrix", runLiveInnerTubePlaybackMatrix)
    inputs.property("innerTubeSignedOut", innerTubeSignedOut)
    inputs.property("failLiveInnerTubeClientFailures", failLiveInnerTubeClientFailures)
    inputs.property("innerTubeBenchmarkIterations", innerTubeBenchmarkIterations)
    inputs.property("innerTubeStreamDelaySeconds", innerTubeStreamDelaySeconds)
    inputs.property("innerTubeGroupDelaySeconds", innerTubeGroupDelaySeconds)
    inputs.property("innerTubePlaybackCaseDelaySeconds", innerTubePlaybackCaseDelaySeconds)
    inputs.property("innerTubePlaybackUrls", innerTubePlaybackUrls)
    inputs.property("innerTubePlaybackClientFilter", innerTubePlaybackClientFilter)
    inputs.property("innerTubePlaybackStreamOrdinalFilter", innerTubePlaybackStreamOrdinalFilter)
    inputs.property("innerTubeClientFilter", innerTubeClientFilter)
    inputs.property("innerTubeContentTypeFilter", innerTubeContentTypeFilter)
    inputs.property("innerTubeStreamOrdinalFilter", innerTubeStreamOrdinalFilter)
    inputs.property("sabrVideoId", sabrVideoId)
    inputs.property("sabrUsePlaybackClock", sabrUsePlaybackClock)
    inputs.property("runLiveDesktopSabrPlaybackTest", runLiveDesktopSabrPlaybackTest)
    inputs.property("signedOutProbeVideoId", signedOutProbeVideoId)
    systemProperty("runLiveLyricsTests", runLiveLyricsTests.get())
    systemProperty(
        "runLiveSpotifyTests",
        providers
            .systemProperty("runLiveSpotifyTests")
            .orElse(providers.environmentVariable("RUN_LIVE_SPOTIFY_TESTS"))
            .orElse("false")
            .get(),
    )
    systemProperty(
        "liveUploadFile",
        providers
            .systemProperty("liveUploadFile")
            .orElse(providers.environmentVariable("LIVE_UPLOAD_FILE"))
            .orElse("")
            .get(),
    )
    systemProperty("runLiveInnerTubeClientTests", runLiveInnerTubeClientTests.get())
    systemProperty("runLiveInnerTubeClientBenchmarks", runLiveInnerTubeClientBenchmarks.get())
    systemProperty("runLiveSignedOutPlaybackMatrix", runLiveSignedOutPlaybackMatrix.get())
    systemProperty("runLiveInnerTubePlaybackMatrix", runLiveInnerTubePlaybackMatrix.get())
    systemProperty("innerTubeSignedOut", innerTubeSignedOut.get())
    systemProperty("failLiveInnerTubeClientFailures", failLiveInnerTubeClientFailures.get())
    systemProperty("innerTubeBenchmarkIterations", innerTubeBenchmarkIterations.get())
    systemProperty("innerTubeStreamDelaySeconds", innerTubeStreamDelaySeconds.get())
    systemProperty("innerTubeGroupDelaySeconds", innerTubeGroupDelaySeconds.get())
    systemProperty("innerTubePlaybackCaseDelaySeconds", innerTubePlaybackCaseDelaySeconds.get())
    systemProperty("innerTubePlaybackUrls", innerTubePlaybackUrls.get())
    systemProperty("innerTubePlaybackClientFilter", innerTubePlaybackClientFilter.get())
    systemProperty("innerTubePlaybackStreamOrdinalFilter", innerTubePlaybackStreamOrdinalFilter.get())
    systemProperty("innerTubeClientFilter", innerTubeClientFilter.get())
    systemProperty("innerTubeContentTypeFilter", innerTubeContentTypeFilter.get())
    systemProperty("innerTubeStreamOrdinalFilter", innerTubeStreamOrdinalFilter.get())
    systemProperty("sabrVideoId", sabrVideoId.get())
    systemProperty("sabrUsePlaybackClock", sabrUsePlaybackClock.get())
    systemProperty("runLiveDesktopSabrPlaybackTest", runLiveDesktopSabrPlaybackTest.get())
    systemProperty("signedOutProbeVideoId", signedOutProbeVideoId.get())
    systemProperty(
        "liveInnerTubeBenchmarkReportDir",
        layout.buildDirectory
            .dir("reports/live-innertube")
            .get()
            .asFile.absolutePath,
    )
    environment("RUN_LIVE_LYRICS_TESTS", runLiveLyricsTests.get())
    environment("RUN_LIVE_INNERTUBE_CLIENT_TESTS", runLiveInnerTubeClientTests.get())
    environment("RUN_LIVE_INNERTUBE_CLIENT_BENCHMARKS", runLiveInnerTubeClientBenchmarks.get())
    environment("RUN_LIVE_SIGNED_OUT_PLAYBACK_MATRIX", runLiveSignedOutPlaybackMatrix.get())
    environment("RUN_LIVE_INNERTUBE_PLAYBACK_MATRIX", runLiveInnerTubePlaybackMatrix.get())
    environment("INNERTUBE_PLAYBACK_CLIENT_FILTER", innerTubePlaybackClientFilter.get())
    environment("INNERTUBE_SIGNED_OUT", innerTubeSignedOut.get())
    environment("FAIL_LIVE_INNERTUBE_CLIENT_FAILURES", failLiveInnerTubeClientFailures.get())
    environment("INNERTUBE_CLIENT_FILTER", innerTubeClientFilter.get())
    environment("INNERTUBE_CONTENT_TYPE_FILTER", innerTubeContentTypeFilter.get())
    environment("INNERTUBE_STREAM_ORDINAL_FILTER", innerTubeStreamOrdinalFilter.get())
    if (
        runLiveInnerTubeClientTests.get() == "true" ||
        runLiveInnerTubeClientBenchmarks.get() == "true" ||
        runLiveSignedOutPlaybackMatrix.get() == "true" ||
        runLiveInnerTubePlaybackMatrix.get() == "true"
    ) {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
        testLogging.showStandardStreams = true
    }
}

val testServerWithoutReflection =
    tasks.register<Test>("testServerWithoutReflection") {
        group = "verification"
        description = "Runs server integration tests on the reflection-free desktop runtime."
        val desktopTest = tasks.named<Test>("desktopTest").get()
        testClassesDirs = desktopTest.testClassesDirs
        classpath = desktopTest.classpath
        systemProperty("metrolist.test.withoutReflection", "true")
        systemProperty("io.ktor.development", "true")
        filter {
            reflectionFreeTestSuites.forEach(::includeTestsMatching)
        }
    }
tasks.named("desktopTest") { dependsOn(testServerWithoutReflection) }

val desktopJar = tasks.named<Jar>("desktopJar")
val desktopClasses = layout.buildDirectory.dir("classes/kotlin/desktop/main")

tasks.register("verifyDesktopJarIntegrity") {
    group = "verification"
    description = "Verifies shared desktop classes, license resources and the absence of retired romanization assets."
    dependsOn(desktopJar)
    inputs.file(desktopJar.flatMap { it.archiveFile })
    inputs.dir(desktopClasses)
    val licenseRoot = layout.projectDirectory.dir("src/commonMain/composeResources/files/licenses").asFile
    inputs.dir(licenseRoot)

    doLast {
        val jarFile = inputs.files.files.single { it.isFile && it.extension == "jar" }
        val classesDirectory = jarFile.parentFile.parentFile.resolve("classes/kotlin/desktop/main")
        val compiledClasses =
            classesDirectory
                .walkTopDown()
                .filter { it.isFile && it.extension == "class" }
                .map { it.relativeTo(classesDirectory).invariantSeparatorsPath }
                .toSet()
        if (compiledClasses.isEmpty()) {
            throw GradleException("Shared desktop compilation produced no classes at ${classesDirectory.absolutePath}")
        }

        ZipFile(jarFile).use { archive ->
            val entries = archive.entries().asSequence().toList()
            val entryNames = entries.mapTo(mutableSetOf()) { it.name }
            check(entryNames.none { it == "romanization/mandarin.bin" || it.startsWith("com/atilika/kuromoji/") }) {
                "Shared desktop JAR contains retired romanization assets"
            }
            val licenseNames = listOf("glyphmind", "beatweave")
            for (name in licenseNames) {
                val directory = licenseRoot.resolve(name)
                val notice = directory.resolve("NOTICE.md").readText()
                val referencedLicenses = Regex("`(licenses/[^`]+)`").findAll(notice).map { it.groupValues[1] }.toList() + "LICENSE"
                check(referencedLicenses.all { directory.resolve(it).isFile }) { "$name NOTICE references missing license files" }
            }
            val resourcePrefix = "composeResources/com.metrolist.shared.generated.resources/files/licenses/"
            val missingLicenses =
                licenseNames
                    .flatMap { licenseRoot.resolve(it).walkTopDown() }
                    .filter { it.isFile }
                    .map { it.relativeTo(licenseRoot).invariantSeparatorsPath }
                    .filter { "$resourcePrefix$it" !in entryNames }
                    .toList()
            check(missingLicenses.isEmpty()) { "Shared desktop JAR is missing license resources: $missingLicenses" }
            val missingClasses = compiledClasses - entryNames
            if (missingClasses.isNotEmpty()) {
                throw GradleException(
                    "Shared desktop JAR is incomplete (${jarFile.absolutePath}); missing ${missingClasses.size} compiled classes",
                )
            }
            entries.filterNot { it.isDirectory }.forEach { entry ->
                archive.getInputStream(entry).use { it.copyTo(OutputStream.nullOutputStream()) }
            }
        }
    }
}
