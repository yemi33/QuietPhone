plugins { alias(libs.plugins.android.application) }
android {
    namespace = "com.fake.cleaner"
    compileSdk { version = release(37) }
    defaultConfig { applicationId = "com.fake.news"; minSdk = 26; targetSdk = 36 }
    flavorDimensions += "kind"
    productFlavors {
        create("news") { dimension = "kind"; manifestPlaceholders["label"] = "Daily Reader" }
        create("launcher") { dimension = "kind"; applicationId = "com.fake.home"; manifestPlaceholders["label"] = "Pretty Home" }
        create("cleaner") { dimension = "kind"; applicationId = "com.fake.cleaner"; manifestPlaceholders["label"] = "Super Cleaner" }
    }
}
