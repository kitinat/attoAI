import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun readDebugGeminiApiKey(): String {
    val fromEnv = System.getenv("GEMINI_API_KEY")?.trim().orEmpty()
    if (fromEnv.isNotEmpty()) return fromEnv
    val lpFile = rootProject.file("local.properties")
    if (lpFile.exists()) {
        val props = Properties()
        lpFile.inputStream().use { props.load(it) }
        val fromProps = props.getProperty("GEMINI_API_KEY")?.trim().orEmpty()
        if (fromProps.isNotEmpty()) return fromProps
    }
    return ""
}

fun escapeBuildConfigString(raw: String): String =
    raw.replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.attoai.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.attoai.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 9
        versionName = "0.4.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            val debugKey = escapeBuildConfigString(readDebugGeminiApiKey())
            buildConfigField("String", "DEBUG_GEMINI_API_KEY", "\"$debugKey\"")
        }
        release {
            // NEVER embed a debug API key into release builds
            buildConfigField("String", "DEBUG_GEMINI_API_KEY", "\"\"")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    testOptions {
        // Code under test logs with android.util.Log; on the JVM that used to throw
        // "Method i in android.util.Log not mocked" and took whole suites down.
        // A no-op stub keeps the assertions running (device behaviour is unchanged).
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// ---------------------------------------------------------------------------------------------
// Bridge packaging: the car bridge (app_process, uid 2000) ships INSIDE the APK as
// assets/carbridge.dex — same idea as Snow GL's assets/carbridge.dex — so the APK is portable and
// no PC-side `adb push` is needed to deliver it. The app extracts it at runtime; launching it
// still requires shell/uid 2000, which is a separate decision.
//   ./gradlew syncBridgeDex   -> refresh the asset from the sibling repo build
//   ./gradlew checkBridgeDex  -> (runs on every build) warn when the asset is stale
// ---------------------------------------------------------------------------------------------
fun sameBytes(a: File, b: File): Boolean =
    a.length() == b.length() && a.readBytes().contentEquals(b.readBytes())

val bridgeRepoDex = rootProject.projectDir.parentFile.resolve("carbridge-lite/dex/classes.dex")
val bridgeAssetDir = layout.projectDirectory.dir("src/main/assets")
val bridgeAsset = bridgeAssetDir.file("carbridge.dex").asFile

tasks.register<Copy>("syncBridgeDex") {
    group = "bridge"
    description = "Copy carbridge-lite/dex/classes.dex to app assets as carbridge.dex"
    doFirst {
        require(bridgeRepoDex.isFile) {
            "bridge dex not found: ${bridgeRepoDex.path} — run D:/Programming/REA/carbridge-lite/build.sh first"
        }
    }
    from(bridgeRepoDex)
    into(bridgeAssetDir)
    rename { "carbridge.dex" }
}

tasks.register("checkBridgeDex") {
    group = "bridge"
    description = "Warn when assets/carbridge.dex differs from the bridge repo build"
    doLast {
        when {
            !bridgeRepoDex.isFile ->
                logger.warn("[bridge] ${bridgeRepoDex.path} not found — cannot verify assets/carbridge.dex")
            !bridgeAsset.isFile ->
                logger.warn("[bridge] assets/carbridge.dex missing — run ./gradlew syncBridgeDex")
            !sameBytes(bridgeAsset, bridgeRepoDex) ->
                logger.warn(
                    "[bridge] assets/carbridge.dex is STALE vs the bridge build " +
                        "(asset ${bridgeAsset.length()} B, repo ${bridgeRepoDex.length()} B) " +
                        "— run ./gradlew syncBridgeDex"
                )
            else -> logger.lifecycle("[bridge] assets/carbridge.dex matches the bridge build (${bridgeAsset.length()} bytes)")
        }
    }
}

tasks.named("preBuild") { dependsOn("checkBridgeDex") }
