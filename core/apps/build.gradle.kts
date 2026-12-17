plugins {
    alias(libs.plugins.lumen.android.library)
}

android { namespace = "app.lumen.core.apps" }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric) {
        // Native graphics and SQLite, which these tests don't use: a large download, often refused by Maven Central.
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
}
