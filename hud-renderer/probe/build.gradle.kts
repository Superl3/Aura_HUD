plugins { id("com.android.application") version "9.5.0" }
android {
    namespace = "com.aurahud.stockx"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.aurahud.stockx"
        minSdk = 34
        targetSdk = 36
        versionCode = 2
        versionName = "0.2-x-home-permissions"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("staged-jni").get().asFile)
}
dependencies { implementation("org.khronos.openxr:openxr_loader_for_android:1.1.65") }

// Use the exact renderer binary from the independently built production APK.
// No source forks, no production package replacement, no private signing keys.
val sourceApk = providers.gradleProperty("sourceApk").map { file(it) }
val stageNative by tasks.registering(Sync::class) {
    from({ zipTree(sourceApk.get()) }) {
        include("lib/arm64-v8a/libaurahud_native.so")
        eachFile { path = path.removePrefix("lib/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("staged-jni"))
    doLast {
        check(destinationDir.resolve("arm64-v8a/libaurahud_native.so").isFile) {
            "Source APK lacks the native renderer"
        }
    }
}
tasks.named("preBuild") { dependsOn(stageNative) }
