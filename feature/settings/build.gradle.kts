plugins {
    alias(libs.plugins.lumen.android.library)
    alias(libs.plugins.lumen.compose)
}

android { namespace = "app.lumen.feature.settings" }

dependencies {
    implementation(project(":core:apps"))
    implementation(project(":core:settings"))
    implementation(project(":core:wallpaper"))
    implementation(project(":core:system"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
