import com.dylanvillacorta.lectoryape.VersionParser
import java.io.File

plugins {
    alias(libs.plugins.android.application)
}

val versionFile: File = file("VERSION")
if (!versionFile.exists()) {
    throw GradleException("No se encontro el archivo VERSION en ${versionFile.absolutePath}")
}
val rawVersionText: String = versionFile.readText()
val appVersionName: String = try {
    VersionParser.parseVersionName(rawVersionText)
} catch (ex: IllegalArgumentException) {
    throw GradleException(ex.message ?: "VERSION invalido.", ex)
}
val appVersionCode: Int = try {
    VersionParser.parseVersionCode(rawVersionText)
} catch (ex: IllegalArgumentException) {
    throw GradleException(ex.message ?: "VERSION invalido.", ex)
}

val envKeystorePath: String? = System.getenv("LECTORYAPE_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val envKeystorePassword: String? = System.getenv("LECTORYAPE_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val envKeyAlias: String? = System.getenv("LECTORYAPE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val envKeyPassword: String? = System.getenv("LECTORYAPE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }

val signingVars = listOf(envKeystorePath, envKeystorePassword, envKeyAlias, envKeyPassword)
val hasReleaseSigning = signingVars.all { it != null }
if (!hasReleaseSigning && signingVars.any { it != null }) {
    logger.warn(
        "Firma de release deshabilitada: faltan variables de entorno " +
            "(se requieren LECTORYAPE_KEYSTORE_PATH, LECTORYAPE_KEYSTORE_PASSWORD, " +
            "LECTORYAPE_KEY_ALIAS y LECTORYAPE_KEY_PASSWORD). Se generara APK sin firmar."
    )
}

android {
    namespace = "com.dylanvillacorta.lectoryape.inspector"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.dylanvillacorta.lectoryape.inspector"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(envKeystorePath!!)
                storePassword = envKeystorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "ALLOW_SHELL_NOTIFICATIONS", "true")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("boolean", "ALLOW_SHELL_NOTIFICATIONS", "false")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":esquemas"))
    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
