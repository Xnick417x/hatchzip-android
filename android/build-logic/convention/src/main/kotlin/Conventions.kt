import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.version(name: String): String =
    findVersion(name).get().requiredVersion

internal fun VersionCatalog.lib(name: String) = findLibrary(name).get()

private fun Project.configureKotlin() {
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.addAll(
                "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
                "-opt-in=kotlinx.coroutines.FlowPreview",
            )
        }
    }
}

private fun Project.composeOptIns() {
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            freeCompilerArgs.addAll(
                "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
                "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
                "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
                "-opt-in=androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi",
                "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
                "-opt-in=androidx.compose.animation.ExperimentalSharedTransitionApi",
                "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            )
        }
    }
}

private fun Project.testDependencies() {
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        // Robolectric's API 36 runtime reaches into java.base, which newer JDKs keep closed.
        jvmArgs(
            "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
            "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
        )
    }
    dependencies {
        "testImplementation"(libs.lib("junit"))
        "testImplementation"(libs.lib("kotlinx-coroutines-test"))
        "testImplementation"(libs.lib("turbine"))
        "testImplementation"(libs.lib("robolectric"))
        "testImplementation"(libs.lib("androidx-test-core"))
        "androidTestImplementation"(libs.lib("androidx-test-ext-junit"))
        "androidTestImplementation"(libs.lib("androidx-test-runner"))
        "androidTestImplementation"(libs.lib("androidx-test-rules"))
        "androidTestImplementation"(libs.lib("kotlinx-coroutines-test"))
    }
}

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")
        pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")
        extensions.configure<LibraryExtension> {
            compileSdk = libs.version("compileSdk").toInt()
            defaultConfig {
                minSdk = libs.version("minSdk").toInt()
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                // Robolectric runs at the test target SDK, which would otherwise be the compile SDK; it has no Android 37 runtime that Espresso works on yet.
                targetSdk = libs.version("targetSdk").toInt()
                unitTests {
                    isIncludeAndroidResources = true
                    isReturnDefaultValues = true
                }
            }
            lint {
                targetSdk = libs.version("targetSdk").toInt()
                warningsAsErrors = false
                abortOnError = true
                checkDependencies = false
            }
        }
        configureKotlin()
        testDependencies()
        dependencies {
            "implementation"(libs.lib("kotlinx-coroutines-android"))
            "implementation"(libs.lib("kotlinx-serialization-json"))
            "implementation"(libs.lib("androidx-core-ktx"))
        }
    }
}

class AndroidComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        composeOptIns()
        pluginManager.withPlugin("com.android.library") {
            extensions.configure<LibraryExtension> { buildFeatures { compose = true } }
        }
        pluginManager.withPlugin("com.android.application") {
            extensions.configure<ApplicationExtension> { buildFeatures { compose = true } }
        }
        dependencies {
            val bom = libs.lib("compose-bom")
            "implementation"(platform(bom))
            "androidTestImplementation"(platform(bom))
            "implementation"(libs.lib("compose-ui"))
            "implementation"(libs.lib("compose-ui-graphics"))
            "implementation"(libs.lib("compose-ui-tooling-preview"))
            "implementation"(libs.lib("compose-foundation"))
            "implementation"(libs.lib("compose-material3"))
            "implementation"(libs.lib("compose-material-icons-extended"))
            "implementation"(libs.lib("androidx-lifecycle-runtime-compose"))
            "debugImplementation"(libs.lib("compose-ui-tooling"))
            "debugImplementation"(libs.lib("compose-ui-test-manifest"))
            "testImplementation"(platform(bom))
            "testImplementation"(libs.lib("compose-ui-test-junit4"))
            "androidTestImplementation"(libs.lib("compose-ui-test-junit4"))
        }
    }
}

class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("hatchzip.android.library")
        pluginManager.apply("hatchzip.android.compose")
        dependencies {
            "implementation"(project(":core:ui"))
            "implementation"(project(":core:data"))
            "implementation"(project(":core:filesystem"))
            "implementation"(project(":core:engine"))
            "implementation"(libs.lib("androidx-lifecycle-viewmodel-compose"))
            "implementation"(libs.lib("androidx-navigation-compose"))
            "implementation"(libs.lib("compose-material3-adaptive"))
            "implementation"(libs.lib("compose-material3-window-size"))
            "implementation"(libs.lib("androidx-activity-compose"))
            "implementation"(libs.lib("coil-compose"))
        }
    }
}

class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.application")
        pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")
        pluginManager.apply("hatchzip.android.compose")
        extensions.configure<ApplicationExtension> {
            compileSdk = libs.version("compileSdk").toInt()
            defaultConfig {
                minSdk = libs.version("minSdk").toInt()
                targetSdk = libs.version("targetSdk").toInt()
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                unitTests {
                    isIncludeAndroidResources = true
                    isReturnDefaultValues = true
                }
            }
        }
        configureKotlin()
        testDependencies()
        dependencies {
            "implementation"(libs.lib("kotlinx-coroutines-android"))
            "implementation"(libs.lib("kotlinx-serialization-json"))
            "implementation"(libs.lib("androidx-core-ktx"))
        }
    }
}
