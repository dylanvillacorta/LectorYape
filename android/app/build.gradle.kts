import com.android.build.api.dsl.ManagedVirtualDevice
import com.dylanvillacorta.lectoryape.VersionParser
import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val versionFile: File = rootProject.file("../VERSION")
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
    namespace = "com.dylanvillacorta.lectoryape"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.dylanvillacorta.lectoryape"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Paquete de Yape configurable en un solo lugar (validar en Etapa 1).
        buildConfigField("String", "YAPE_PACKAGE_NAME", "\"com.bcp.innovacxion.yapeapp\"")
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
            buildConfigField("boolean", "LOG_OTHER_PACKAGES", "true")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("boolean", "ALLOW_SHELL_NOTIFICATIONS", "false")
            buildConfigField("boolean", "LOG_OTHER_PACKAGES", "false")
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

    sourceSets {
        getByName("test") {
            java.directories.add(rootProject.file("buildSrc/src/main/java").absolutePath)
        }
        getByName("androidTest") {
            assets.directories.add("$projectDir/schemas")
        }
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
    implementation(project(":esquemas"))
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
