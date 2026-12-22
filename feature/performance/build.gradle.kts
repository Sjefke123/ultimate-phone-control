plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "com.ultimate.phonecontrol.performance" }

dependencies {
    implementation(project(":core"))
    implementation(project(":design"))
}
