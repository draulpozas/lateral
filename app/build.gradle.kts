import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Las claves de firma van en local.properties, que no está en el repositorio. Sin ellas se firma con la de pruebas:
// vale para instalarla en un móvil propio, no para repartirla.
val secrets = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val store: String? = secrets.getProperty("RELEASE_STORE_FILE")

android {
    namespace = "app.lateral"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.lateral"
        minSdk = 26
        targetSdk = 34
        versionCode = 14
        versionName = "0.6.2"
    }
    signingConfigs {
        if (store != null) create("release") {
            storeFile = rootProject.file(store)
            storePassword = secrets.getProperty("RELEASE_STORE_PASSWORD")
            keyAlias = secrets.getProperty("RELEASE_KEY_ALIAS")
            keyPassword = secrets.getProperty("RELEASE_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (store != null) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.maxParallelForks = 2 }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Lector de QR de los servicios de Google: pone él la cámara y la pantalla.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    constraints {
        implementation("androidx.fragment:fragment:1.8.9") { because("la que trae el lector no se entiende con los permisos de androidx.activity") }
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // Pantallas sin emulador.
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
