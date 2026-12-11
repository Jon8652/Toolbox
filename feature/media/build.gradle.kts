plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
}
