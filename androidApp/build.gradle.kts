import java.net.URI
import java.security.MessageDigest
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.util.Base64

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

// A distribution may constrain the public HTTPS default to operator-held keys.
// Android checks the pins during TLS, before sending credentials. A pin set
// always includes a second, independently held key so rotation is possible.
val relayPins = providers.gradleProperty("sprigsRelayPins").orNull?.let { raw ->
    val host = URI(starterRelay).host
    require(starterRelay.startsWith("https://") &&
        host.matches(Regex("[a-zA-Z0-9.-]+[.][a-zA-Z0-9-]*[a-zA-Z][a-zA-Z0-9-]*"))) {
        "sprigsRelayPins requires a default HTTPS DNS hostname"
    }
    raw.split(',').map { it.trim() }.distinct().also { pins ->
        require(pins.size >= 2 && pins.all { pin ->
            val bytes = Base64.getDecoder().decode(pin)
            bytes.size == 32 && Base64.getEncoder().encodeToString(bytes) == pin
        }) { "Provide at least two distinct base64 SHA-256 SPKI pins, including a backup" }
    }
}

abstract class GenerateRelayPins : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val policy: RegularFileProperty
    @get:Input abstract val host: Property<String>
    @get:Input abstract val pins: ListProperty<String>
    @get:OutputDirectory abstract val resources: DirectoryProperty

    @TaskAction
    fun generate() {
        val template = policy.get().asFile.readText()
        val end = "</network-security-config>"
        check(template.trimEnd().endsWith(end))
        val values = pins.get().joinToString("\n") { """            <pin digest="SHA-256">$it</pin>""" }
        val file = resources.file("xml/pinned_relay_network.xml").get().asFile
        file.parentFile.mkdirs()
        file.writeText(template.substringBeforeLast(end) + """    <domain-config cleartextTrafficPermitted="false">
        <domain includeSubdomains="false">${host.get()}</domain>
        <pin-set>
$values
        </pin-set>
    </domain-config>
$end
""")
    }
}

relayPins?.let { keys ->
    androidComponents.onVariants { variant ->
        val generator = tasks.register<GenerateRelayPins>("generate${variant.name.replaceFirstChar { it.uppercase() }}RelayPins") {
            policy.set(layout.projectDirectory.file("src/main/res/xml/relay_network.xml"))
            host.set(URI(starterRelay).host.lowercase())
            pins.set(keys)
        }
        variant.sources.res!!.addGeneratedSourceDirectory(generator, GenerateRelayPins::resources)
    }
}

val withMls = providers.gradleProperty("sprigsFoundation").map { it.toBooleanStrict() }.getOrElse(true)
val withFirebase = providers.gradleProperty("sprigsFirebase").orNull == "true"
android {
    if (withFirebase) {
        sourceSets.getByName("main").java.srcDir("src/firebase/kotlin")
    } else sourceSets.getByName("main").java.srcDir("src/free/kotlin")
    if (withMls) {
        val native = rootProject.file("build/foundation/jni")
        require(listOf("arm64-v8a", "x86_64").all { native.resolve("$it/libsprigs_jni.so").isFile }) {
            "Run scripts/android-engine.sh first or use -PsprigsFoundation=false for a compatibility build"
        }
        sourceSets.getByName("main").jniLibs.srcDir(native)
    }
    namespace = "messaging.android"
    compileSdk = 36
    sourceSets.getByName("main").assets.srcDir(rootProject.file("relay/ui/legal"))
    defaultConfig {
        applicationId = "org.example.messaging.preview"
        if (withMls) applicationIdSuffix = ".foundation"
        minSdk = 26
        targetSdk = 36
        manifestPlaceholders["firebaseEnabled"] = withFirebase.toString()
        if(withFirebase) {
            for ((label,resource) in mapOf("sprigsAppId" to "google_app_id","sprigsSenderId" to "gcm_defaultSenderId","sprigsApiKey" to "google_api_key","sprigsProjectId" to "project_id")) {
                val value=providers.gradleProperty(label).orNull
                if(value!=null) {
                    require(value.matches(Regex("[a-zA-Z0-9._:-]+")))
                    resValue("string",resource,value)
                }
            }
        }
        versionCode = 11
        versionName = "0.4.0-alpha.1"
        manifestPlaceholders["relayNetwork"] =
            if (relayPins == null) "@xml/relay_network" else "@xml/pinned_relay_network"
        // Android checks this host's assetlinks.json. It only covers the default HTTPS port.
        val inviteOrigin = URI(starterRelay)
        val inviteLinks = inviteOrigin.scheme == "https" && inviteOrigin.port in setOf(-1, 443)
        manifestPlaceholders["inviteLinks"] = inviteLinks.toString()
        manifestPlaceholders["inviteHost"] =
            if (inviteLinks) inviteOrigin.host.lowercase() else "disabled.invalid"
        buildConfigField("String", "DEFAULT_RELAY", "\"$starterRelay\"")
        if (providers.gradleProperty("isolatedTest").isPresent) applicationIdSuffix = ".qa"
    }
    applicationVariants.all {
        resValue("string","app_package",applicationId)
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
    implementation("org.unifiedpush.android:connector:3.3.6")
    if (withFirebase) implementation("com.google.firebase:firebase-messaging:25.0.1")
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

// Include BOMs and metadata entries in the graph review. Hash original upstream
// archives separately, excluding the locally compiled shared project.
val verifyRuntimeLicenses by tasks.registering {
    group = "verification"
    doLast {
        val review = rootProject.file("LICENSES")
        val prefix=if(withFirebase)"android-firebase" else "android"
        val expected = review.resolve("$prefix-runtime.txt").readLines()
        val hashes = review.resolve("$prefix-artifacts.sha256").readLines()
        for (variant in listOf("debug", "release")) {
            val graph = configurations.getByName(variant + "RuntimeClasspath")
            val resolved = graph.incoming.resolutionResult.allComponents
                .map { it.id }.filterIsInstance<ModuleComponentIdentifier>()
                .map { it.displayName }.sorted()
            val actual = graph.resolvedConfiguration.resolvedArtifacts
                .filter { it.id.componentIdentifier is ModuleComponentIdentifier }
                .map { artifact ->
                    val digest = MessageDigest.getInstance("SHA-256").digest(artifact.file.readBytes())
                    digest.joinToString("") { "%02x".format(it) } + "  " + artifact.file.name
                }.sorted()
            check(resolved == expected && actual == hashes) {
                val report = layout.buildDirectory.dir("reports/license-review/$variant").get().asFile
                report.mkdirs()
                report.resolve("graph.txt").writeText(resolved.joinToString("\n") + "\n")
                report.resolve("artifacts.sha256").writeText(actual.joinToString("\n") + "\n")
                "Review changed runtime dependencies and notices. See $report and docs/DEPENDENCIES.md"
            }
            logger.lifecycle("$variant matched ${resolved.size} reviewed entries and ${actual.size} archives")
        }
    }
}

tasks.named("check") { dependsOn(verifyRuntimeLicenses) }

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
