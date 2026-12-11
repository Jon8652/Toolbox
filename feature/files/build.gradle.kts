plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(project(":core:catalog"))
    testImplementation(libs.junit)
}
