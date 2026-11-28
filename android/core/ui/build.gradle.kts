plugins {
    alias(libs.plugins.hatchzip.library)
    alias(libs.plugins.hatchzip.compose)
}

android {
    namespace = "io.github.xnick417x.hatch.ui"
}

dependencies {
    api(project(":core:filesystem"))
    implementation(libs.compose.material3.adaptive)
    implementation(libs.compose.material3.window.size)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.androidx.activity.compose)
}
