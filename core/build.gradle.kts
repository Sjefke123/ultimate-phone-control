plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.ultimate.phonecontrol.core"
    buildFeatures { aidl = true }
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.core.ktx)
    api(libs.coroutines)
    api(libs.datastore)
    api(libs.work)
    api(libs.room.runtime)
    api(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.shizuku.api)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.shizuku.api)
}
