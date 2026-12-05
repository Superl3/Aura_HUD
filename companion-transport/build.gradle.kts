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
    implementation(project(":wireless-bridge"))
    implementation(project(":core-contract"))
    testImplementation(libs.junit)
    // Match I's GatewayConnector version; host-only integration fixture, not shipped in APK.
    testImplementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation(libs.coroutines.test)
}
