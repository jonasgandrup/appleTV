plugins {
    alias(libs.plugins.lumen.android.library)
}

android { namespace = "app.lumen.core.apps" }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
