plugins { kotlin("multiplatform") }
kotlin {
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
    jvm()
    sourceSets.jvmMain { kotlin.srcDir("../engine/bindings") }
    sourceSets.jvmTest { resources.srcDir("../protocol/fixtures") }
    sourceSets.jvmMain.dependencies { implementation("com.google.code.gson:gson:2.11.0") }
    js(IR) { browser(); binaries.executable() }
    listOf(iosArm64(), iosSimulatorArm64(), iosX64(), macosArm64(), macosX64()).forEach {
        it.binaries.framework {
            baseName = "MessagingCore"
            isStatic = true
        }
    }
}

val relayTests = listOf(
    "JourneyTest", "InvitationJourneyTest", "MessengerTest.threeInstallations", "MessengerTest.managedSwift", "MessengerTest.appleConnectedModel",
    "IndependenceTest.communitySurvivesShutdown", "IndependenceTest.nativeHandles", "IndependenceTest.federatedSwift",
    "IndependenceTest.radioPayloadEstimate"
).map { "messaging.client.$it" }

val peers = mapOf(
    "Go relay" to "SPRIGS_GO_TEST_RELAY",
    "Swift" to "SPRIGS_SWIFT_PEER",
    "Browser handles" to "SPRIGS_HANDLE_BROWSER",
    "Linked browser" to "SPRIGS_LINK_TEST"
)
val relay = providers.environmentVariable("SPRIGS_GO_TEST_RELAY")
tasks.withType<Test>().configureEach {
    if (System.getenv("SPRIGS_MLS_TEST") != "1") filter.excludeTestsMatching("messaging.client.FoundationTest")
    for (key in peers.values) providers.environmentVariable(key).orNull?.let { environment(key, it) }
    if (relay.isPresent) outputs.upToDateWhen { false }
    else if (name == "jvmTest") relayTests.forEach { filter.excludeTestsMatching(it) }
    if (!providers.environmentVariable("SPRIGS_SWIFT_PEER").isPresent) {
        filter.excludeTestsMatching("messaging.client.IndependenceTest.federatedSwift")
        filter.excludeTestsMatching("messaging.client.MessengerTest.appleConnectedModel")
        filter.excludeTestsMatching("messaging.client.MessengerTest.managedSwift")
        filter.excludeTestsMatching("messaging.client.InvitationJourneyTest.invitationsWithApple")
    }
    if (!providers.environmentVariable("SPRIGS_HANDLE_BROWSER").isPresent)
        filter.excludeTestsMatching("messaging.client.InvitationJourneyTest.invitationsWithBrowser")
    doFirst {
        for ((peer, key) in peers) {
            val enabled = relay.isPresent && System.getenv(key) != null
            logger.lifecycle("$peer ${if (enabled) "enabled" else "skipped"} ($key)")
        }
    }
}

tasks.register<Test>("integrationTest") {
    group = "verification"
    description = "Run connected client journeys against a disposable Go relay."
    val jvm = tasks.named<Test>("jvmTest").get()
    testClassesDirs = jvm.testClassesDirs
    classpath = jvm.classpath
    relayTests.forEach { filter.includeTestsMatching(it) }
    doFirst { check(relay.isPresent) { "Set SPRIGS_GO_TEST_RELAY to the test relay executable" } }
}
