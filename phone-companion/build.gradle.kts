plugins { alias(libs.plugins.android.application) }
android {
    namespace = "io.github.superl3.aurahud.phone"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "io.github.superl3.aurahud.phone"
        minSdk = libs.versions.phoneMinSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-bootstrap"
    }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(libs.activity)
    testImplementation(libs.junit)
}
