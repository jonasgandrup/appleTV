import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

/**
 * What every module of Atrium builds with. Changing a number here changes it for all of them.
 *
 * targetSdk, which changes how Android treats the app on the TV, is set by the app module alone
 * (see AndroidApplicationConventionPlugin): raising it is a decision of its own, to be tried on the TV.
 */
internal object Sdk {
    const val COMPILE = 37
    /** Compose and AndroidX need the first minor update to API 37 at least. */
    const val COMPILE_MINOR = 1
    const val MIN = 26
    const val TARGET = 35
}

/** The Java version the code is compiled for. Kotlin follows it, as AGP builds Kotlin itself. */
internal val JAVA = JavaVersion.VERSION_17

internal fun CommonExtension.configureAndroid() {
    compileSdk {
        version = release(Sdk.COMPILE) { minorApiLevel = Sdk.COMPILE_MINOR }
    }
    defaultConfig.minSdk = Sdk.MIN
    compileOptions.sourceCompatibility = JAVA
    compileOptions.targetCompatibility = JAVA
}

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")
