plugins {
    alias(libs.plugins.lumen.android.application)
    alias(libs.plugins.lumen.compose)
}

/** The version people see, raised by hand. Which build it is comes from git; see [buildName]. */
val appVersion = "0.1.0"

/**
 * The key every build is signed with, named in ~/.gradle/gradle.properties so it stays out of the
 * repository; see docs/INSTALL.md. Android installs an update only if it's signed with the same key as
 * what's installed, and getting past that means uninstalling, which loses all of Atrium's settings.
 * Without one, builds are signed with the debug key of the machine they're built on.
 */
val signingKey: String? = providers.gradleProperty("atrium.signing.storeFile").orNull

android {
    namespace = "app.lumen.launcher"

    defaultConfig {
        applicationId = "app.lumen.launcher"
        // Kept the same on purpose: Android won't install a lower one over a higher one, so numbering
        // builds here would mean uninstalling, and losing settings, to go back to an earlier build.
        versionCode = 1
        versionName = buildName()
    }

    signingConfigs {
        if (signingKey != null) {
            create("shared") {
                storeFile = file(signingKey)
                // A copied debug keystore needs nothing more: these are what every debug keystore uses.
                storePassword = providers.gradleProperty("atrium.signing.storePassword").getOrElse("android")
                keyAlias = providers.gradleProperty("atrium.signing.keyAlias").getOrElse("androiddebugkey")
                keyPassword = providers.gradleProperty("atrium.signing.keyPassword").getOrElse("android")
            }
        }
    }

    buildTypes {
        val key = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
        debug {
            signingConfig = key
        }
        release {
            // R8 makes Compose noticeably smoother on the Chromecast's modest CPU.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = key
        }
    }
}

/**
 * The version, the number of commits and the commit it was built from, like "0.1.0 (52 · a1b2c3d)", as
 * Settings → About shows it. Just the version where git can't say, as in a copy of the source without it.
 */
fun buildName(): String {
    fun git(vararg args: String): String? = try {
        providers.exec {
            commandLine("git", *args)
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim().ifEmpty { null }
    } catch (e: Exception) {
        null
    }
    val commits = git("rev-list", "--count", "HEAD") ?: return appVersion
    val commit = git("rev-parse", "--short", "HEAD") ?: return appVersion
    return "$appVersion ($commits · $commit)"
}

dependencies {
    implementation(project(":core:apps"))
    implementation(project(":core:settings"))
    implementation(project(":core:wallpaper"))
    implementation(project(":core:system"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:home"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
}
