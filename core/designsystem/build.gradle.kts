plugins {
    alias(libs.plugins.lumen.android.library)
    alias(libs.plugins.lumen.compose)
}

android { namespace = "app.lumen.core.designsystem" }

dependencies {
    api(project(":core:wallpaper"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.junit)
}
