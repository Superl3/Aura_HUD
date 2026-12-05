import com.android.build.api.artifact.SingleArtifact
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Element

plugins { alias(libs.plugins.android.application) }
android {
    namespace = "io.github.superl3.aurahud"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildFeatures { buildConfig = true }
    // Keep the exact independently built HEV binary, so APK receipt hashes
    // can be checked byte for byte. No effect on the Native XR library.
    packaging { jniLibs.keepDebugSymbols.add("**/libhev-socks5-tunnel.so") }
    testOptions { unitTests.isIncludeAndroidResources = true }
    sourceSets.named("main") {
        jniLibs.directories += "../wireless-bridge/build/generated/hev/jniLibs"
        assets.directories += "../wireless-bridge/build/generated/hev/assets"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "io.github.superl3.aurahud"
        minSdk = libs.versions.puckMinSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        val s6Gestures = project.providers.gradleProperty("auraS6Gestures").orNull == "true"
        val naturalTrial = project.providers.gradleProperty("auraM3NaturalTrial").orNull == "true"
        val s6Probe = s6Gestures || naturalTrial || project.providers.gradleProperty("auraS6Probe").orNull == "true"
        // Keep the single installed package and its data. Profiles have distinct codes.
        // A later default release must advance above every distributed trial code.
        versionCode = when {
            naturalTrial -> 17
            s6Gestures -> 18
            s6Probe -> 19
            else -> 16
        }
        buildConfigField("boolean", "M3_NATURAL_TRIAL", naturalTrial.toString())
        versionName = when {
            naturalTrial -> "0.5.1-r3-review-natural-trial"
            s6Gestures -> "0.5.1-r3-review-s6-gestures"
            s6Probe -> "0.5.1-r3-review-s6-probe"
            else -> "0.5.1-r3-review"
        }
        buildConfigField("boolean", "S6_PROBE", s6Probe.toString())
        buildConfigField("boolean", "S6_GESTURES", s6Gestures.toString())
    }
}
// Robolectric otherwise fetches its Android runtime directly from Maven,
// outside Gradle's artifact checks. Resolve the exact API34 runtime through
// normal dependency verification, then use Robolectric's offline resolver.
val robolectricRuntime by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val prepareRobolectricRuntime = tasks.register<Sync>("prepareRobolectricRuntime") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-runtime"))
}
tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricRuntime)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-runtime").get().asFile.absolutePath)
}
dependencies {
    add(robolectricRuntime.name, "org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    implementation(project(":wireless-bridge"))
    implementation(project(":core-contract"))
    implementation(project(":hud-renderer"))
    implementation(project(":hardware"))
    implementation(project(":feature-utility"))
    implementation(project(":feature-assistant"))
    implementation(project(":companion-transport"))
    implementation(project(":system-control"))
    implementation(libs.okhttp)
    implementation(libs.activity)
    implementation(libs.coroutines.android)
    implementation(libs.xr.runtime)
    implementation(libs.xr.scenecore)
    implementation(libs.xr.arcore)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}


// The two XR libraries contribute identical optional uses-native-library elements.
// The standard manifest merger retains duplicates even with tools:node="replace".
// Normalize only that exact declaration in the public AGP merged-manifest pipeline.
// No permissions, broker declarations, other library entries or start modes are removed.
abstract class NormalizeXrManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty
    @get:OutputFile
    abstract val normalizedManifest: RegularFileProperty
    @get:OutputFile
    abstract val evidenceManifest: RegularFileProperty

    @TaskAction
    fun normalize() {
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(mergedManifest.get().asFile)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val app = doc.getElementsByTagName("application").item(0) as Element
        val entries = app.getElementsByTagName("uses-native-library")
        val matching = (0 until entries.length).map { entries.item(it) as Element }
            .filter { it.parentNode === app && it.getAttributeNS(androidNs, "name") == "libopenxr.google.so" }
        check(matching.isNotEmpty()) { "Missing OpenXR native-library declaration" }
        check(matching.all { it.getAttributeNS(androidNs, "required") == "false" }) {
            "Unexpected OpenXR library requirement; refusing to change manifest semantics"
        }
        val first = matching.first()
        check(matching.all { first.isEqualNode(it) }) {
            "OpenXR declarations differ; refusing to remove nonidentical entries"
        }
        matching.drop(1).forEach { app.removeChild(it) }
        val output = normalizedManifest.get().asFile
        output.parentFile.mkdirs()
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(output))
        val evidence = evidenceManifest.get().asFile
        evidence.parentFile.mkdirs()
        output.copyTo(evidence, overwrite = true)
        logger.lifecycle("Normalized optional OpenXR native library: ${matching.size} -> 1")
    }
}

androidComponents.onVariants { variant ->
    val task = tasks.register<NormalizeXrManifest>("normalize${variant.name.replaceFirstChar { it.uppercase() }}XrManifest") {
        evidenceManifest.set(layout.buildDirectory.file("outputs/aurahud/${variant.name}/AndroidManifest.xml"))
    }
    variant.artifacts.use(task)
        .wiredWithFiles(NormalizeXrManifest::mergedManifest, NormalizeXrManifest::normalizedManifest)
        .toTransform(SingleArtifact.MERGED_MANIFEST)
}

// Missing or stale HEV must fail a Puck APK/AAB build, not merely CI's
// post-build evidence step. Host unit tests remain runnable without NDK29.
val verifyHevForPackage = tasks.register<Exec>("verifyHevForPackage") {
    group = "verification"
    description = "Check pinned HEV build inputs, ABI, binaries and licenses"
    workingDir(rootProject.projectDir)
    val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    commandLine(python, "tools/ci/hev_provenance.py", "verify")
}
androidComponents.onVariants { variant ->
    val capital = variant.name.replaceFirstChar { it.uppercase() }
    tasks.configureEach {
        if (name in setOf("package$capital", "package"+capital+"Bundle", "bundle$capital"))
            dependsOn(verifyHevForPackage)
    }
}
