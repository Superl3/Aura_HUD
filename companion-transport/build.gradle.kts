plugins { alias(libs.plugins.android.library) }
android {
    namespace = "io.github.superl3.aurahud.transport"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig { minSdk = libs.versions.phoneMinSdk.get().toInt() }
}
dependencies {
    implementation(project(":core-contract"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
