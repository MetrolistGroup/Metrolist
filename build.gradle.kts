import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

@Suppress("DSL_SCOPE_VIOLATION")
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.ksp) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.protobuf) apply false
    alias(libs.plugins.sentry.android) apply false
    alias(libs.plugins.sentry.jvm) apply false
}

val minimumJavaVersion = Runtime.Version.parse("25.0.5.1")
require(Runtime.version().feature() == 25 && Runtime.version() >= minimumJavaVersion) {
    "Java $minimumJavaVersion or a newer Java 25 update is required to fix CVE-2026-114938. Update the Gradle JVM."
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}

abstract class KotlinCompileSlot : BuildService<BuildServiceParameters.None>

/** A value source, so the configuration cache is discarded when the heap size changes. */
abstract class GradleHeapBytes : ValueSource<Long, ValueSourceParameters.None> {
    override fun obtain(): Long = Runtime.getRuntime().maxMemory()
}

// Kotlin compiles inside the Gradle JVM. Two targets of :shared at once overflow the local 4 GB heap and stall in GC.
val kotlinCompileSlot =
    gradle.sharedServices.registerIfAbsent("kotlinCompileSlot", KotlinCompileSlot::class) {
        maxParallelUsages.set(1)
    }
val heapFitsParallelCompiles = providers.of(GradleHeapBytes::class) {}.get() >= 6L * 1024 * 1024 * 1024

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")

    configure<KtlintExtension> {
        version.set("1.8.0")
        filter {
            exclude { element -> element.file.invariantSeparatorsPath.contains("/build/generated/") }
        }
    }

    tasks.withType<BaseKtLintCheckTask>().configureEach {
        exclude { element ->
            element.file.invariantSeparatorsPath.let { path ->
                path.contains("/build/generated/") || path.contains("/build/kspCaches/")
            }
        }
    }

    // KSP output is a source directory too, so linting it by task dependency would compile the module first.
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        extensions.getByType<KotlinMultiplatformExtension>().sourceSets.all {
            val sourceSet = this
            val sourceSetName = name.replaceFirstChar(Char::uppercaseChar)
            val taskNames = setOf("runKtlintCheckOver${sourceSetName}SourceSet", "runKtlintFormatOver${sourceSetName}SourceSet")
            tasks.withType<BaseKtLintCheckTask>().named { it in taskNames }.configureEach {
                val generatedSources =
                    project.layout.buildDirectory
                        .get()
                        .asFile
                setSource(sourceSet.kotlin.srcDirs.filterNot { it.startsWith(generatedSources) })
            }
        }
    }

    // Tests that touch Settings.shared would otherwise rewrite the developer's own desktop profile and keyring entry.
    // Linux only: on Windows and macOS a new profile would import old logins from the registry or Keychain and delete them there.
    val isLinux = System.getProperty("os.name") == "Linux"
    val useDesktopSession = providers.environmentVariable("INNERTUBE_USE_DESKTOP_SESSION").orNull == "true"
    tasks.withType<Test>().configureEach {
        val profile = project.layout.buildDirectory.dir("test-data/$name").get().asFile
        environment("XDG_DATA_HOME", profile.resolve("data").path)
        // The live InnerTube tests in this task can ask for the desktop login.
        if (!isLinux || (useDesktopSession && name == "desktopTest")) return@configureEach
        listOf("CONFIG", "STATE", "CACHE").forEach { environment("XDG_${it}_HOME", profile.resolve(it.lowercase()).path) }
        environment("DBUS_SESSION_BUS_ADDRESS", "unix:path=/nonexistent")
        systemProperty("java.util.prefs.userRoot", profile.path)
    }

    if (!heapFitsParallelCompiles) {
        tasks.withType<KotlinJvmCompile>().configureEach { usesService(kotlinCompileSlot) }
    }
}
