import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

val resolvedNdkVersion: String = run {
    val props = Properties()
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.isFile) {
        localPropsFile.inputStream().use { props.load(it) }
    }
    val sdkDir = props.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    val defaultDir = sdkDir?.let { File(it, "ndk/${flutter.ndkVersion}/source.properties") }
    if (defaultDir != null && defaultDir.isFile) {
        flutter.ndkVersion
    } else {
        sdkDir?.let { File(it, "ndk").listFiles() }
            ?.filter { it.isDirectory && File(it, "source.properties").isFile }
            ?.map { it.name }
            ?.sortedDescending()
            ?.firstOrNull()
            ?: flutter.ndkVersion
    }
}

android {
    namespace = "io.github.joeyzhou.omi.omi_ai_companion"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = resolvedNdkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "io.github.joeyzhou.omi.omi_ai_companion"
        minSdk = flutter.minSdkVersion
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
