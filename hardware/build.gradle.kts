plugins { alias(libs.plugins.android.library) }
android {
    namespace = "io.github.superl3.aurahud.hardware"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        minSdk = libs.versions.puckMinSdk.get().toInt()
        testInstrumentationRunner = "io.github.superl3.aurahud.hardware.R2MediaInstrumentation"
    }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(libs.xr.runtime)
    implementation(libs.xr.arcore)
    implementation(libs.xr.scenecore)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
