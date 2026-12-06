plugins { alias(libs.plugins.android.library) }
// Default Puck builds exclude ML Kit code and dependencies. Enable only after
// M confirms device eligibility or obtains Google's written permission.
val mlKitApproved = providers.gradleProperty("auraMlKitTranslationApproved").orNull == "true"
android {
    sourceSets.named("main") {
        kotlin.directories += if (mlKitApproved) "src/mlkitApproved/kotlin" else "src/mlkitDisabled/kotlin"
    }
    if (!mlKitApproved) sourceSets.named("test") {
        kotlin.directories += "src/mlkitDisabledTest/kotlin"
    }
    namespace = "io.github.superl3.aurahud.assistant"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig { minSdk = libs.versions.puckMinSdk.get().toInt() }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(libs.coroutines.android)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("org.json:json:20240303")
    // Remains excluded from the default build; eligibility review is still required.
    if (mlKitApproved) implementation(libs.mlkit.translate)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
