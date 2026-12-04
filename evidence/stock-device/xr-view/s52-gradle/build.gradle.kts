plugins { id("com.android.application") version "9.5.0" }
android {
    namespace = "com.aurahud.stockview"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.aurahud.stockview.s52"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.2-s52"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}
