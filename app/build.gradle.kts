import com.android.build.api.variant.ApplicationVariant

plugins {
    id("com.android.application")
    kotlin("plugin.serialization") version "2.5.0"
    kotlin("plugin.compose") version "2.5.0"
}

// Mboard: la versión sale de la etiqueta vX.Y o vX.Y.Z: de MBOARD_VERSION (en GitHub Actions, la etiqueta publicada)
// o, si no está, de la última etiqueta de git. versionCode = X*10000 + Y*100 + Z, así cada versión es mayor que la
// anterior (la 4.1 tenía 4101, la 4.2 tendrá 40200).
data class AppVersion(val name: String, val code: Int)

val appVersion: AppVersion = run {
    val fromEnv = providers.environmentVariable("MBOARD_VERSION").orNull?.takeIf { it.isNotBlank() }
    val tag = fromEnv ?: runCatching {
        providers.exec {
            commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim()
    }.getOrDefault("")
    val match = Regex("""v?(\d+)\.(\d{1,2})(?:\.(\d{1,2}))?""").matchEntire(tag)
    if (match == null) {
        if (fromEnv != null) throw GradleException("MBOARD_VERSION '$fromEnv' no es una versión válida (vX.Y o vX.Y.Z)")
        return@run AppVersion("0.0-dev", 1) // sin etiquetas (p. ej. las pruebas en GitHub Actions)
    }
    val (major, minor, patch) = match.destructured
    AppVersion(tag.removePrefix("v"), major.toInt() * 10000 + minor.toInt() * 100 + (patch.toIntOrNull() ?: 0))
}

android {
    compileSdk = 37

    defaultConfig {
        applicationId = "com.mboard.keyboard"
        minSdk = 23
        targetSdk = 37
        versionCode = appVersion.code
        versionName = appVersion.name
        ndk {
            abiFilters.clear()
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64"))
        }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }

    // Mboard: firma de release opcional, leída de variables de entorno (ver README y release.yml).
    // Sin MBOARD_KEYSTORE_FILE, assembleRelease genera un APK sin firmar, como antes.
    val keystoreFile = providers.environmentVariable("MBOARD_KEYSTORE_FILE").orNull
    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = providers.environmentVariable("MBOARD_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("MBOARD_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("MBOARD_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug { // for development only; it installs as the same app as release, but with a different signature
            isMinifyEnabled = false
            isJniDebuggable = false
        }
        create("runTests") { // build variant for running tests on CI that skips tests known to fail
            isMinifyEnabled = false
            isJniDebuggable = false
        }

        androidComponents.onVariants { variant: ApplicationVariant ->
            variant.outputs.forEach { output ->
                if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                    output.outputFileName = "Mboard_${defaultConfig.versionName}-${variant.buildType}.apk"
                }
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }

    externalNativeBuild {
        ndkBuild {
            path = File("src/main/jni/Android.mk")
        }
    }
    ndkVersion = "28.0.13004108"

    packaging {
        jniLibs {
            // shrinks APK by 3 MB, zipped size unchanged
            useLegacyPackaging = true
        }
    }

    // AGP 9 only creates unit test tasks for the tested build type, so without this there is no testRunTestsUnitTest
    testBuildType = "runTests"

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    namespace = "com.mboard.keyboard.latin"
    lint {
        abortOnError = true
    }
}

dependencies {
    // androidx
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.autofill:autofill:1.3.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // compose
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2026.09.00")) // newer requires compileSdk 37.1
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.navigation:navigation-compose:2.9.8") // 2.10 requires minSdk 24
    implementation("sh.calvin.reorderable:reorderable:3.1.0") // for easier re-ordering
    implementation("com.github.skydoves:colorpicker-compose:1.3.0") // for user-defined colors

    // test
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:runner:1.7.0")
    testImplementation("androidx.test:core:1.7.0")
}
