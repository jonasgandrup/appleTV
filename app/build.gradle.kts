import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Your own key, made once by tools/create_signing_key.sh. It's kept outside the project, which is public.
val signingFile = file(System.getenv("ATRIUM_SIGNING") ?: "${System.getProperty("user.home")}/.atrium/signing.properties")
val signing = if (signingFile.isFile) Properties().apply { signingFile.inputStream().use(::load) } else null

android {
    namespace = "app.lumen.launcher"
    compileSdk = 35

    signingConfigs {
        if (signing != null) create("release") {
            storeFile = signingFile.resolveSibling(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }

    defaultConfig {
        applicationId = "app.lumen.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // R8 makes Compose noticeably smoother on the Chromecast's modest CPU.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without a key of your own, this computer's debug key still gives an APK that installs. Another
            // computer's debug key differs, so its builds can't update that one.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core:apps"))
    implementation(project(":core:settings"))
    implementation(project(":core:system"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:home"))
    implementation(project(":feature:settings"))

    implementation(platform(libs.compose.bom))
    implementation(libs.bundles.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
}

tasks.matching { it.name == "packageRelease" }.configureEach {
    val note = if (signing != null) "Signing with your own key." else
        "Signing with this computer's debug key. Run tools/create_signing_key.sh once for a key of your own."
    doLast { logger.lifecycle(note) }
}
