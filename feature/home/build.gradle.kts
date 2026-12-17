plugins {
    alias(libs.plugins.lumen.android.library)
    alias(libs.plugins.lumen.compose)
}

android {
    namespace = "app.lumen.feature.home"
    // The screen's tests run on Robolectric, which needs the app's resources.
    testOptions.unitTests.isIncludeAndroidResources = true
}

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
    testImplementation(libs.robolectric) {
        // Native graphics and SQLite, which these tests don't use: a large download, often refused by Maven Central.
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.datastore.preferences)
    // The empty activity the screen's tests show it in.
    debugImplementation(libs.compose.ui.test.manifest)
}
