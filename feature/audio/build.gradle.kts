plugins { alias(libs.plugins.android.library) }

android { namespace = "dev.toolbox.feature.audio" }

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
    implementation(project(":core:media"))
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
