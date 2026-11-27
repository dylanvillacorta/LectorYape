import com.android.build.api.dsl.ManagedVirtualDevice
import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

fun parseVersionCode(versionText: String): Int {
    val trimmed = versionText.trim()
    val match = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)$").matchEntire(trimmed)
        ?: throw GradleException(
            "Formato de VERSION invalido: '$trimmed'. Se esperaba X.Y.Z (ejemplo: 0.1.0)."
        )
    val (major, minor, patch) = match.destructured
    return major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
}

val versionFile: File = rootProject.file("../VERSION")
if (!versionFile.exists()) {
    throw GradleException("No se encontro el archivo VERSION en ${versionFile.absolutePath}")
}
val appVersionName: String = versionFile.readText().trim()
val appVersionCode: Int = parseVersionCode(appVersionName)

val keystorePath: String? = System.getenv("LECTORYAPE_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val keystorePassword: String? = System.getenv("LECTORYAPE_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val keyAlias: String? = System.getenv("LECTORYAPE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val keyPassword: String? = System.getenv("LECTORYAPE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }

val hasReleaseSigning = keystorePath != null &&
    keystorePassword != null &&
    keyAlias != null &&
    keyPassword != null

android {
    namespace = "com.dylanvillacorta.lectoryape"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dylanvillacorta.lectoryape"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        managedDevices {
            localDevices {
                create("api33") {
                    device = "Pixel"
                    apiLevel = 33
                    systemImageSource = "google"
                    require64Bit = true
                }
            }
        }
    }
}

kotlin {
    jvmToolchain(21)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
