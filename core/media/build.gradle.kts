plugins { alias(libs.plugins.android.library) }

android { namespace = "dev.toolbox.core.media" }

dependencies {
    implementation(libs.coroutines.android)
    implementation(libs.ffmpegkit)
}
