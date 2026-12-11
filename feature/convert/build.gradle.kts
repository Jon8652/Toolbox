plugins { alias(libs.plugins.android.library) }

android { namespace = "dev.toolbox.feature.convert" }

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:media"))
    implementation(project(":core:processing"))
    implementation(project(":feature:image"))
    implementation(project(":feature:pdf"))
    implementation(project(":feature:text"))
    implementation(libs.coroutines.android)
    implementation(libs.pdfbox)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.exif)
}
