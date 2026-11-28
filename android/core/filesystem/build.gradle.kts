plugins {
    alias(libs.plugins.hatchzip.library)
}

android {
    namespace = "dev.hatchzip.files"
}

dependencies {
    api(project(":core:engine"))
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.documentfile)
    implementation(libs.commons.net)
    implementation(libs.jsch)
}
