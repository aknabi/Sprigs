plugins { kotlin("multiplatform") }
kotlin {
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
    jvm()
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

tasks.withType<Test>().configureEach {
    val browser = providers.environmentVariable("SPRIGS_LINK_TEST")
    if (browser.isPresent) environment("SPRIGS_LINK_TEST", browser.get())
    val handles = providers.environmentVariable("SPRIGS_HANDLE_BROWSER")
    if (handles.isPresent) environment("SPRIGS_HANDLE_BROWSER", handles.get())
    val swift = providers.environmentVariable("SPRIGS_SWIFT_PEER")
    if (swift.isPresent) environment("SPRIGS_SWIFT_PEER", swift.get())
    val relay = providers.environmentVariable("SPRIGS_GO_TEST_RELAY")
    if (relay.isPresent) {
        environment("SPRIGS_GO_TEST_RELAY", relay.get())
        outputs.upToDateWhen { false }
    } else {
        filter.excludeTestsMatching("messaging.client.JourneyTest")
        filter.excludeTestsMatching("messaging.client.MessengerTest.threeInstallations")
        filter.excludeTestsMatching("messaging.client.IndependenceTest.communitySurvivesShutdown")
        filter.excludeTestsMatching("messaging.client.IndependenceTest.nativeHandles")
        filter.excludeTestsMatching("messaging.client.IndependenceTest.radioPayloadEstimate")
    }
}
