plugins { alias(libs.plugins.android.library) }

android { namespace = "dev.toolbox.feature.devtools" }

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
