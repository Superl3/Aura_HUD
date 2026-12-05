import com.android.build.api.dsl.ApplicationExtension
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}

// Pin resolved production and host-test dependency graphs in RM-owned shared
// lockfiles, rather than editing another lane's module build script.
subprojects {
    dependencyLocking {
        val profile = if (providers.gradleProperty("auraMlKitTranslationApproved").orNull == "true")
            "dependency-locks-mlkit" else "dependency-locks"
        lockFile = rootProject.file("gradle/" + profile + "/" + project.name + ".lockfile")
        lockMode = LockMode.STRICT
    }
    configurations.configureEach {
        if (name == "robolectricRuntime" || name.matches(Regex("(debug|release)(UnitTest)?(Compile|Runtime)Classpath"))) {
            resolutionStrategy.activateDependencyLocking()
        }
    }
    tasks.register("resolveR2DependencyLocks") {
        group = "verification"
        doLast {
            configurations.filter {
                it.isCanBeResolved && (it.name == "robolectricRuntime" || it.name.matches(Regex("(debug|release)(UnitTest)?(Compile|Runtime)Classpath")))
            }.forEach { configuration ->
                val unresolved = configuration.incoming.resolutionResult.allDependencies.filterIsInstance<org.gradle.api.artifacts.result.UnresolvedDependencyResult>()
                check(unresolved.isEmpty()) { unresolved.joinToString { it.attempted.displayName } }
            }
        }
    }
    // Explicit operator-only profile. Ordinary CI remains ephemeral debug and
    // cannot be used as S7 update-compatible evidence. Never provision or read
    // keys without this property; package IDs and version codes are unchanged.
    plugins.withId("com.android.application") {
        if (providers.gradleProperty("auraS7Signing").orNull == "true") {
            val role = when (project.name) {
                "app" -> "PUCK"
                "phone-companion" -> "PHONE"
                else -> error("Unknown S7 signing role")
            }
            fun required(suffix: String): String =
                providers.environmentVariable("AURA_S7_" + role + "_" + suffix).orNull
                    ?.takeIf { it.isNotBlank() }
                    ?: error("S7 signing: missing provisioned " + role + " " + suffix)
            val store = rootProject.file(required("KEYSTORE"))
            val storeSecret = required("STORE_PASSWORD")
            val alias = required("KEY_ALIAS")
            val keySecret = required("KEY_PASSWORD")
            val expected = required("EXPECTED_CERT_SHA256").replace(":", "").lowercase()
            check(expected.matches(Regex("[0-9a-f]{64}"))) { "Invalid expected S7 certificate fingerprint" }
            val keyStore = KeyStore.getInstance(store, storeSecret.toCharArray())
            check(keyStore.isKeyEntry(alias)) { "S7 signer alias is not a key entry" }
            val cert = checkNotNull(keyStore.getCertificate(alias)) { "S7 signer certificate unavailable" }
            val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(actual == expected) { "S7 signer differs from operator-approved installed certificate" }
            extensions.configure<ApplicationExtension> {
                val s7 = signingConfigs.create("s7Provisioned") {
                    storeFile = store
                    storePassword = storeSecret
                    keyAlias = alias
                    keyPassword = keySecret
                    storeType = keyStore.type
                }
                buildTypes.getByName("debug").signingConfig = s7
            }
        }
    }
}
