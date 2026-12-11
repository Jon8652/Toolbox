plugins { alias(libs.plugins.android.library) }

android { namespace = "dev.toolbox.feature.video" }

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
    implementation(libs.coroutines.android)
    implementation(project(":core:media"))
    implementation(project(":feature:image"))
    implementation(libs.ffmpegkit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
