plugins { id("com.android.application") version "9.5.0" }
android {
    namespace = "com.aurahud.stockxr"
    compileSdk = 36
    defaultConfig { applicationId = "com.aurahud.stockxr"; minSdk = 34; targetSdk = 36; versionCode = 1; versionName = "0.1-s4" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.12.4")
    implementation("androidx.xr.runtime:runtime:1.0.0")
    implementation("androidx.xr.scenecore:scenecore:1.0.0")
    implementation("androidx.xr.arcore:arcore:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

