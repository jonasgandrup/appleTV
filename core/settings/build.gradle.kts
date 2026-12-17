plugins {
    alias(libs.plugins.lumen.android.library)
}

android { namespace = "app.lumen.core.settings" }

dependencies {
    api(project(":core:wallpaper"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
