plugins { kotlin("multiplatform") version "2.2.21" }
kotlin {
    jvm()
    js(IR) { browser(); binaries.executable() }
    listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach {
        it.binaries.framework {
            baseName = "MessagingCore"
            isStatic = true
        }
    }
}
