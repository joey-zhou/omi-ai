import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import java.io.File
import java.util.Properties

allprojects {
    repositories {
        google()
        mavenCentral()
    }
}

val newBuildDir: Directory =
    rootProject.layout.buildDirectory
        .dir("../../build")
        .get()
rootProject.layout.buildDirectory.value(newBuildDir)

// Resolve Android SDK from local.properties or env so subprojects reuse an already-installed
// local NDK instead of stalling on a 700+ MB download on throttled networks.
val resolvedSdkDir: String? = run {
    val props = Properties()
    val localProps = file("local.properties")
    if (localProps.isFile) {
        localProps.inputStream().use { props.load(it) }
    }
    props.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
}

val localInstalledNdk: String? = resolvedSdkDir
    ?.let { File(it, "ndk").listFiles() }
    ?.filter { it.isDirectory && File(it, "source.properties").isFile }
    ?.map { it.name }
    ?.sortedDescending()
    ?.firstOrNull()

fun shouldFallbackNdk(configured: String?): Boolean {
    if (localInstalledNdk == null) {
        return false
    }
    return configured == null || resolvedSdkDir == null ||
        !File(resolvedSdkDir, "ndk/$configured/source.properties").isFile
}

subprojects {
    val newSubprojectBuildDir: Directory = newBuildDir.dir(project.name)
    project.layout.buildDirectory.value(newSubprojectBuildDir)

    plugins.withId("com.android.application") {
        project.extensions.findByType(ApplicationAndroidComponentsExtension::class.java)?.finalizeDsl { dsl ->
            if (shouldFallbackNdk(dsl.ndkVersion)) {
                dsl.ndkVersion = localInstalledNdk!!
            }
        }
    }
    plugins.withId("com.android.library") {
        project.extensions.findByType(LibraryAndroidComponentsExtension::class.java)?.finalizeDsl { dsl ->
            if (shouldFallbackNdk(dsl.ndkVersion)) {
                dsl.ndkVersion = localInstalledNdk!!
            }
        }
    }
}
subprojects {
    project.evaluationDependsOn(":app")
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
