plugins { alias(libs.plugins.android.library) }
android {
    namespace = "io.github.superl3.aurahud.systemcontrol"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        minSdk = libs.versions.puckMinSdk.get().toInt()
        testInstrumentationRunner = "io.github.superl3.aurahud.systemcontrol.ReadOnlyProbe"
    }
}
dependencies {
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
