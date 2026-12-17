plugins {
    alias(libs.plugins.lumen.android.library)
}

android { namespace = "app.lumen.core.system" }

dependencies {
    implementation(project(":core:settings"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
}
