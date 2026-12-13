plugins { kotlin("multiplatform") }
kotlin {
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
    jvm()
    js(IR) { browser(); binaries.executable() }
    listOf(iosArm64(), iosSimulatorArm64(), iosX64(), macosArm64(), macosX64()).forEach {
        it.binaries.framework {
            baseName = "MessagingCore"
            isStatic = true
        }
    }
}
