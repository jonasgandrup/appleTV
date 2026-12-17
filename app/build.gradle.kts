plugins {
    alias(libs.plugins.lumen.android.application)
    alias(libs.plugins.lumen.compose)
}

android {
    namespace = "app.lumen.launcher"

    defaultConfig {
        applicationId = "app.lumen.launcher"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // R8 makes Compose noticeably smoother on the Chromecast's modest CPU.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Sideloaded builds are signed with the debug key so `assembleRelease` installs out of the box.
            // Replace with your own signing config before distributing.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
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
