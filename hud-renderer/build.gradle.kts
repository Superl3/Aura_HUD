plugins { alias(libs.plugins.android.library) }
android {
    namespace = "io.github.superl3.aurahud.renderer"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()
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
            version = libs.versions.cmake.get()
        }
    }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(libs.activity)
    implementation(libs.xr.runtime)
    implementation(libs.xr.scenecore)
    implementation(libs.coroutines.android)
    implementation(libs.openxr.loader)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

// The first CI step runs dependency-free policy tests. The module task also
// exercises the actual TrackingSampler with pinned OpenXR and Android JNI headers.
val hostLoader = libs.openxr.loader.get()
val hostHeaderAar = configurations.detachedConfiguration(
    dependencies.create("${hostLoader.module}:${hostLoader.versionConstraint.requiredVersion}@aar")
).apply { isTransitive = false }
val hostHeaders = layout.buildDirectory.dir("native-host-headers")
val hostPrebuilt = when {
    System.getProperty("os.name").startsWith("Windows", ignoreCase = true) -> "windows-x86_64"
    System.getProperty("os.name").startsWith("Mac", ignoreCase = true) -> "darwin-x86_64"
    else -> "linux-x86_64"
}
val extractNativeHostHeaders by tasks.registering(Sync::class) {
    from({ zipTree(hostHeaderAar.singleFile) }) {
        include("prefab/modules/headers/include/openxr/**")
        eachFile { path = path.removePrefix("prefab/modules/headers/include/") }
        includeEmptyDirs = false
    }
    from(androidComponents.sdkComponents.sdkDirectory.map {
        it.file("ndk/${libs.versions.ndk.get()}/toolchains/llvm/prebuilt/$hostPrebuilt/sysroot/usr/include/jni.h")
    })
    into(hostHeaders)
}
val nativeHostTest by tasks.registering(Exec::class) {
    group = "verification"
    workingDir(projectDir)
    dependsOn(extractNativeHostHeaders)
    environment("RX_NATIVE_HEADERS",hostHeaders.get().asFile.absolutePath)
    environment("RX_REQUIRE_NATIVE_HEADERS","1")
    commandLine("bash", "src/test/cpp/run-host-tests.sh", layout.buildDirectory.dir("native-host-tests").get().asFile.absolutePath)
}
if (System.getProperty("os.name").startsWith("Linux", ignoreCase = true)) {
    tasks.matching { it.name == "testDebugUnitTest" }.configureEach { dependsOn(nativeHostTest) }
}
