import java.net.URI
import java.security.MessageDigest

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Miuix 0.9.5-rc07 was tagged before Maven Central publication.
// Build the Android source sets from the exact upstream release without package credentials.
val upstreamCommit = "b461048b56b03983076a7c86d242410c8a1d3553"
val upstreamDigest = "a866f8c359f6a0cde6e00cf9021f4b6f5ff54fac75746433fb86eca135968c98"
val cachedZip = gradle.gradleUserHomeDir.resolve("caches/deltaharmonica/miuix-$upstreamCommit.zip")
val upstreamModules = listOf("core", "material", "squircle", "blur", "icons-symbol", "ui", "glass", "preference")
val offlineBuild = gradle.startParameter.isOffline
abstract class MiuixSources : DefaultTask() {
    @get:Input abstract val revision: Property<String>
    @get:Input abstract val digest: Property<String>
    @get:Input abstract val modules: ListProperty<String>
    @get:Internal abstract val archive: RegularFileProperty
    @get:Internal abstract val offline: Property<Boolean>
    @get:OutputDirectory abstract val sources: DirectoryProperty
    @get:OutputDirectory abstract val profiles: DirectoryProperty
    @get:Inject abstract val archives: ArchiveOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun extract() {
        val file = archive.get().asFile
        val commit = revision.get()
        val bytes = if (file.exists()) file.readBytes() else {
            check(!offline.get()) { "Run once without --offline to fetch Miuix 0.9.5-rc07" }
            val url = URI("https://codeload.github.com/compose-miuix-ui/miuix/zip/$commit")
            url.toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }.getInputStream().use { it.readBytes() }
        }
        check(MessageDigest.getInstance("SHA-256").digest(bytes).toHexString() == digest.get()) {
            "Unexpected Miuix source archive checksum for $commit"
        }
        if (!file.exists()) {
            file.parentFile.mkdirs()
            file.writeBytes(bytes)
        }
        val upstream = archives.zipTree(file)
        val paths = modules.get().map { "miuix-$commit/miuix-$it/src" }
        files.sync {
            from(upstream)
            into(sources)
            for (path in paths) {
                include("$path/commonMain/kotlin/**", "$path/androidMain/kotlin/**")
            }
        }
        files.sync {
            from(upstream)
            into(profiles)
            for (path in paths) include("$path/androidMain/baselineProfiles/baseline-prof.txt")
            includeEmptyDirs = false
            eachFile { relativePath = RelativePath(true, relativePath.segments[1] + ".txt") }
        }
    }
}

val unpackMiuix = tasks.register<MiuixSources>("unpackMiuix") {
    revision.set(upstreamCommit)
    digest.set(upstreamDigest)
    modules.set(upstreamModules)
    archive.set(cachedZip)
    offline.set(offlineBuild)
    sources.set(layout.buildDirectory.dir("upstream"))
    profiles.set(layout.buildDirectory.dir("profiles"))
}

androidComponents.onVariants { variant ->
    variant.sources.baselineProfiles?.addGeneratedSourceDirectory(unpackMiuix, MiuixSources::profiles)
}

kotlin {
    android {
        namespace = "com.huanhren.miuix"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 26
        buildToolsVersion = "37.0.0"
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    sourceSets {
        for (target in listOf("commonMain", "androidMain")) {
            named(target) {
                for (module in upstreamModules) {
                    kotlin.srcDir(unpackMiuix.flatMap {
                        it.sources.dir("miuix-$upstreamCommit/miuix-$module/src/$target/kotlin")
                    })
                }
            }
        }
        androidMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.8.0")
        }
        commonMain.dependencies {
            api("org.jetbrains.compose.foundation:foundation:1.13.0")
            api("org.jetbrains.androidx.lifecycle:lifecycle-runtime:2.11.0")
            implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
            implementation("com.materialkolor:material-color-utilities:6.1.0")
        }
    }
}
