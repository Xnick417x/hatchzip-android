plugins {
    alias(libs.plugins.hatchzip.library)
}

android {
    namespace = "io.github.xnick417x.hatch.data"
}

dependencies {
    api(project(":core:filesystem"))
    implementation(libs.androidx.datastore.preferences)
}
