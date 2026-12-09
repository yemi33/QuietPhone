import com.google.gms.googleservices.GoogleServicesTask
import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val quietPhoneId = "com.quietphone.app"
val analyticsEnabled = providers.gradleProperty("qpAnalytics").orElse("false").map {
    it.toBooleanStrictOrNull() ?: throw GradleException("qpAnalytics must be true or false.")
}.get()
val analyticsSource = if (analyticsEnabled) "analyticsEnabled" else "analyticsDisabled"

if (analyticsEnabled) {
    if (file("google-services.json").exists()) {
        throw GradleException("Remove app/google-services.json; -PqpAnalytics=true requires per-variant Firebase config.")
    }
    val configs = listOf("debug", "release").associateWith { variant ->
        val path = "src/$variant/google-services.json"
        val config = layout.projectDirectory.file(path)
        val json = providers.fileContents(config).asText.orNull
            ?: throw GradleException("-PqpAnalytics=true requires app/$path; obtain it from the Firebase project owner.")
        if (json.isBlank()) throw GradleException("Invalid Firebase JSON in app/$path: the file is empty.")
        val document = try {
            JsonSlurper().parseText(json) as? Map<*, *>
        } catch (e: groovy.json.JsonException) {
            throw GradleException("Invalid Firebase JSON in app/$path.", e)
        }
        val clients = document?.get("client") as? List<*>
        val hasApp = clients.orEmpty().any { client ->
            val info = (client as? Map<*, *>)?.get("client_info") as? Map<*, *>
            val androidInfo = info?.get("android_client_info") as? Map<*, *>
            androidInfo?.get("package_name") == quietPhoneId
        }
        if (!hasApp) throw GradleException("app/$path must contain a Firebase Android client for $quietPhoneId.")
        config.asFile
    }
    pluginManager.apply(libs.plugins.google.services.get().pluginId)
    androidComponents.onVariants { variant ->
        variant.sources.manifests.addStaticManifestFile("src/analyticsEnabled/AndroidManifest.xml")
        val config = configs.getValue(variant.name)
        val taskName = variant.name.replaceFirstChar { it.uppercaseChar() }
        tasks.named<GoogleServicesTask>("process${taskName}GoogleServices") {
            // Ignore all fallback locations that the plugin would otherwise search.
            googleServicesJsonFiles.set(listOf(config))
        }
    }
}

android {
    namespace = quietPhoneId
    compileSdk { version = release(37) }
    defaultConfig {
        applicationId = quietPhoneId
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "QP_ANALYTICS", analyticsEnabled.toString())
    }
    sourceSets.named("main") { kotlin.directories.add("src/$analyticsSource/java") }
    // The release key and its password come from scripts/release.sh, never from a file in the project.
    val keystore = System.getenv("QP_KEYSTORE")
    val password = System.getenv("QP_KEY_PASSWORD")
    val canSignRelease = !keystore.isNullOrBlank() && !password.isNullOrBlank()
    signingConfigs {
        if (canSignRelease) create("release") {
            storeFile = file(requireNotNull(keystore))
            storePassword = password
            keyAlias = "quietphone"
            keyPassword = password
        }
    }
    buildTypes {
        release {
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}
dependencies {
    if (analyticsEnabled) {
        implementation(platform(libs.firebase.bom))
        implementation(libs.firebase.analytics)
    }
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.espresso.intents)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
