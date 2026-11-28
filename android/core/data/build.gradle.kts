plugins {
    alias(libs.plugins.hatchzip.library)
}

android {
    namespace = "dev.hatchzip.data"
}

dependencies {
    api(project(":core:filesystem"))
    implementation(libs.androidx.datastore.preferences)
}
