import com.android.build.api.variant.HostTestBuilder

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}
// Release signing credentials are stored outside the repository.
val releaseStoreFilePath =
    providers.gradleProperty("DH_RELEASE_STORE_FILE").orNull

val releaseStorePassword =
    providers.gradleProperty("DH_RELEASE_STORE_PASSWORD").orNull

val releaseKeyAlias =
    providers.gradleProperty("DH_RELEASE_KEY_ALIAS").orNull

val releaseKeyPassword =
    providers.gradleProperty("DH_RELEASE_KEY_PASSWORD").orNull

val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {

    namespace = "com.huanhren.deltaharmonica"
    buildToolsVersion = "37.0.0"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.huanhren.deltaharmonica"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "2.9.0"

        testInstrumentationRunner =
            "com.huanhren.deltaharmonica.AccessibilityTestRunner"
    }

    // 正式 Release 签名
    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {

        // 正式版本使用自己的长期签名
        getByName("release") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }

        // 保留原来的测试版本配置
        create("timing") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".timing"
            versionNameSuffix = "-timing-r4"
            matchingFallbacks += "debug"
        }

        create("instrumented") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".instrumented"
            matchingFallbacks += "debug"
            isDebuggable = true
        }
    }

    testBuildType = "instrumented"

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
    }
}

// Package the repository copies so the offline About page always matches the release.
abstract class ProjectLicenseAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val documents: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val folder = outputDirectory.dir("DeltaHarmonica").get().asFile
        folder.mkdirs()
        for (document in documents) document.copyTo(folder.resolve(document.name), overwrite = true)
    }
}

androidComponents {
    beforeVariants { variant ->
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
    onVariants { variant ->
        val licenses = tasks.register<ProjectLicenseAssets>("generate${variant.name.replaceFirstChar { it.uppercase() }}ProjectLicenses") {
            documents.from(rootProject.file("LICENSE"), rootProject.file("NOTICE"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(licenses, ProjectLicenseAssets::outputDirectory)
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val miuixVersion = "0.9.5-rc06"
    val composeVersion = "1.13.0"

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation("top.yukonga.miuix.kmp:miuix-ui:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-preference:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-blur:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-material:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-glass:$miuixVersion")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol:$miuixVersion")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.datastore:datastore-preferences:1.1.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("dev.atsushieno:ktmidi-jvm:0.9.2") { exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7"); exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8") }
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    // Keep the Android UI test artifacts aligned with Compose Multiplatform's Android runtime.
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:$composeVersion")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}


