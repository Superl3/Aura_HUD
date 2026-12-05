plugins { alias(libs.plugins.android.application) }
android {
    sourceSets.named("main") {
        kotlin.directories += "../companion-transport/src/main/kotlin/io/github/superl3/aurahud/transport/wire"
    }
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
        versionCode = 14
        versionName = "0.4.12-n-r2-companion-candidate"
    }
}
dependencies {
    implementation(project(":wireless-bridge"))
    implementation(project(":core-contract"))
    implementation(libs.activity)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
}
