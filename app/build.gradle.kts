plugins { alias(libs.plugins.android.application) }
android {
    namespace = "io.github.superl3.aurahud"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "io.github.superl3.aurahud"
        minSdk = libs.versions.puckMinSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-bootstrap"
    }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(project(":hud-renderer"))
    implementation(project(":hardware"))
    implementation(project(":feature-utility"))
    implementation(project(":feature-assistant"))
    implementation(project(":companion-transport"))
    implementation(libs.activity)
    testImplementation(libs.junit)
}
