plugins { alias(libs.plugins.android.library) }
android {
    namespace = "io.github.superl3.aurahud.assistant"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig { minSdk = libs.versions.puckMinSdk.get().toInt() }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(libs.coroutines.android)
    // Module-local pin pending M's version-catalog review.
    implementation("com.google.mlkit:translate:17.0.3")
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
