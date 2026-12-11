plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.toolbox.feature.image"
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
}

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
    implementation(libs.exif)
    implementation("androidx.heifwriter:heifwriter:1.2.0")
    implementation(libs.hilt.android)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
