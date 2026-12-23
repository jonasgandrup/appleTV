plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Robolectric otherwise downloads Android itself in the middle of a test, where a passing network error
// fails it. Let Gradle fetch and cache it like any other dependency. It wants the version the tests ask
// for with @Config(sdk = [34]) and the newest one it knows. Both go with Robolectric's own version.
val robolectricAndroid = configurations.create("robolectricAndroid") { isTransitive = false }
dependencies {
    robolectricAndroid("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    robolectricAndroid("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
}
val copyRobolectricAndroid = tasks.register<Sync>("copyRobolectricAndroid") {
    // Resolved by name one at a time, since Gradle would otherwise keep only the newest.
    robolectricAndroid.dependencies.forEach { from(configurations.detachedConfiguration(it).apply { isTransitive = false }) }
    into(layout.buildDirectory.dir("robolectric"))
}
subprojects {
    afterEvaluate {
        val used = configurations.findByName("testImplementation")?.dependencies?.any { it.group == "org.robolectric" } == true
        if (used) tasks.withType<Test>().configureEach {
            dependsOn(copyRobolectricAndroid)
            systemProperty("robolectric.offline", "true")
            systemProperty("robolectric.dependency.dir", copyRobolectricAndroid.get().destinationDir.path)
        }
    }
}
