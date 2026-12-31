import java.security.MessageDigest
plugins { id("com.android.application") version "8.13.2" }

providers.gradleProperty("castBuildDir").orNull?.let { layout.buildDirectory.set(file(it)) }
val repo = rootDir.resolve("../..").canonicalFile
val jniRoot = file(providers.gradleProperty("castJniDir").get())
val screen = providers.gradleProperty("castMode").getOrElse("probe").let { require(it in listOf("screen","probe")); it == "screen" }
val expectedLib = if (screen) "arm64-v8a/libfadcast_screen.so" else "arm64-v8a/libfadcast_probe.so"
val lib = jniRoot.resolve(expectedLib)
require(lib.isFile && jniRoot.walkTopDown().filter { it.isFile }.toList() == listOf(lib)) { "Stage only $expectedLib" }
val sha = MessageDigest.getInstance("SHA-256").digest(lib.readBytes()).joinToString("") { "%02x".format(it) }
require(sha == providers.gradleProperty("castJniSha256").get()) { "Unexpected verification library" }
// Compile/link needs no identity. The explicit package action supplies a fresh local lab identity.
val lab = providers.environmentVariable("CAST_LAB_HOME").orNull?.let { file(it) }
val leaseSource = tasks.register<Sync>("prepareSharedLease") {
    from(repo.resolve("app/src/full/java/com/fadcam/fadrec/ProjectionLease.java")); from(repo.resolve("native/pionprobe/platform/android/" + if(screen) "screen/ScreenNative.java" else "probe/PionProbe.java")); into(layout.buildDirectory.dir("generated/cast-lease"))
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(leaseSource) }
android {
    namespace = "com.fadcam"; compileSdk = 36
    defaultConfig {
        applicationId = if(screen) "org.fadcam.lab.screen.sender" else "org.fadcam.lab.sender"; minSdk = 29; targetSdk = 36
        versionCode = 1; versionName = "1-lab"; ndk { abiFilters += "arm64-v8a" }
        buildConfigField("boolean", "FADCAST_PION_PROBE", (!screen).toString())
    }
    defaultConfig.buildConfigField("boolean","FADCAST_SCREEN_INTERNAL",screen.toString())
    buildFeatures { buildConfig = true }
    signingConfigs {
        lab?.let { identity ->
            create("lab") {
                storeFile = identity.resolve("lab.p12")
                storePassword = identity.resolve("password").readText().trimEnd()
                keyAlias = "cast-lab"
                keyPassword = storePassword
            }
        }
    }
    buildTypes { getByName("debug") { signingConfig = signingConfigs.findByName("lab") } }
    androidComponents.beforeVariants { if(it.buildType != "debug") it.enable = false }
    sourceSets.getByName("main") {
        if(screen) manifest.srcFile("src/screen/AndroidManifest.xml")
        java.srcDirs("src/main/java", repo.resolve("app/src/full/java/com/fadcam/fadrec/cast"), layout.buildDirectory.dir("generated/cast-lease"))
        res.srcDir(repo.resolve("app/src/full/res")); jniLibs.srcDirs(jniRoot)
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    packaging { jniLibs.keepDebugSymbols += if(screen) "**/libfadcast_screen.so" else "**/libfadcast_probe.so" }
}
dependencies {
    implementation("androidx.fragment:fragment:1.6.2"); implementation("androidx.activity:activity:1.13.0"); implementation("androidx.core:core:1.18.0")
    implementation("org.conscrypt:conscrypt-android:2.10.0"); coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
