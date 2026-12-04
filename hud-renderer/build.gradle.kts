plugins { alias(libs.plugins.android.library) }
android {
    namespace = "io.github.superl3.aurahud.renderer"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = "27.0.12077973"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        minSdk = libs.versions.puckMinSdk.get().toInt()
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += "-DANDROID_STL=c++_static" }
        }
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { prefab = true }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(libs.activity)
    implementation(libs.xr.runtime)
    implementation(libs.xr.scenecore)
    implementation(libs.coroutines.android)
    implementation("org.khronos.openxr:openxr_loader_for_android:1.1.65")
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

// Run the same dependency-free C++ policy regression from the existing Android CI
// on its Linux host. Explicit task is also usable without a device.
val nativeHostTest by tasks.registering(Exec::class) {
    group = "verification"
    workingDir(projectDir)
    commandLine("bash", "src/test/cpp/run-host-tests.sh", layout.buildDirectory.dir("native-host-tests").get().asFile.absolutePath)
}
if (System.getProperty("os.name").startsWith("Linux", ignoreCase = true)) {
    tasks.matching { it.name == "testDebugUnitTest" }.configureEach { dependsOn(nativeHostTest) }
}
