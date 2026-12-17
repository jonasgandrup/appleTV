plugins {
    alias(libs.plugins.lumen.android.library)
    alias(libs.plugins.lumen.compose)
}

android { namespace = "app.lumen.feature.home" }

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(project(":core:apps"))
    implementation(libs.androidx.core.ktx)
    implementation(project(":core:settings"))
    implementation(project(":core:wallpaper"))
    implementation(project(":core:system"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
