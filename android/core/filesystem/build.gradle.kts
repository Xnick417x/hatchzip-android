plugins {
    alias(libs.plugins.hatchzip.library)
}

android {
    namespace = "io.github.xnick417x.hatch.files"
}

dependencies {
    api(project(":core:engine"))
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.documentfile)
    implementation(libs.commons.net)
    implementation(libs.jsch)
}
