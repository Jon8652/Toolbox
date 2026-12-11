plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.toolbox.feature.pdf"
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
}

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
    implementation(libs.pdfbox)
    constraints {
        // PDFBox-Android's published POM predates the current provider fixes.
        listOf("bcprov", "bcpkix", "bcutil").forEach { component ->
            implementation("org.bouncycastle:${component}-jdk15to18:${libs.versions.bouncycastle.get()}")
        }
    }
    implementation(libs.hilt.android)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
