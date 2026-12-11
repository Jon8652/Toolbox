plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(project(":core:catalog"))
    implementation(project(":core:processing"))
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.snakeyaml:snakeyaml-engine:2.10")
    implementation("org.commonmark:commonmark:0.33.0")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.google.re2j:re2j:1.9")
    testImplementation(libs.junit)
}
