import java.net.URI

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val starterRelay = providers.gradleProperty("sprigsRelay").orNull?.let {
    val url = URI(it)
    require(url.scheme == "https" && url.host != null && url.userInfo == null &&
        url.rawQuery == null && url.rawFragment == null && url.path in listOf("", "/") &&
        (url.port == -1 || url.port in 1..65535)) { "sprigsRelay must be an HTTPS origin" }
    it.trimEnd('/')
} ?: "http://127.0.0.1:8789"

android {
    namespace = "messaging.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.example.messaging.preview"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.3.2-alpha"
        buildConfigField("String", "DEFAULT_RELAY", "\"$starterRelay\"")
        if (providers.gradleProperty("isolatedTest").isPresent) applicationIdSuffix = ".qa"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":shared"))
    implementation("com.google.zxing:core:3.5.3")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.compose.material3.adaptive:adaptive:1.2.0")
    implementation("androidx.compose.material3.adaptive:adaptive-layout:1.2.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"
    // The local relay harness provisions a fresh pair for each integration run.
    val codes = providers.environmentVariable("SPRIGS_UI_CODES")
    if (codes.isPresent) {
        environment("SPRIGS_UI_CODES", codes.get())
        outputs.upToDateWhen { false }
    } else {
        exclude("**/RelayScreenTest*")
    }
}
