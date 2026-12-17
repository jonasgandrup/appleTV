plugins {
    alias(libs.plugins.lumen.android.library)
}

android { namespace = "app.lumen.core.wallpaper" }

dependencies {
    implementation(libs.kotlinx.coroutines.android)
}
