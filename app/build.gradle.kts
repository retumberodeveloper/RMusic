import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.onda.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.retum.music"
        minSdk = 26
        targetSdk = 35
        ndk { abiFilters += "arm64-v8a" }          // solo ARM64: no hay librerías para otras arquitecturas
        resourceConfigurations += listOf("es", "en")
        versionCode = 148
        versionName = "1.32.91"
    }
    signingConfigs {
        // Clave fija del proyecto: es lo que hace que las actualizaciones se puedan instalar encima de la versión
        // anterior. Si cada construcción firma con una clave distinta, Android responde "Aplicación no instalada".
        // La clave está en el repositorio a propósito (app gratuita y distribuida por GitHub), no es una clave de tienda.
        create("fija") {
            val ks = rootProject.file("signing/rmusic-fija.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "rmusic-fija-2026"
                keyAlias = "rmusic"
                keyPassword = "rmusic-fija-2026"
            }
        }
        create("release") {
            val props = Properties()
            val f = rootProject.file("app/key.properties")
            if (f.exists()) props.load(f.inputStream())
            if (f.exists()) {
                storeFile = file(props.getProperty("storeFile") ?: "retumplayer-release.jks")
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sin key.properties el release queda SIN firmar (no se instala): así no se publica por error con la clave de depuración.
            signingConfig = if (rootProject.file("app/key.properties").exists()) signingConfigs.getByName("release") else null
        }
        debug {
            // El APK que se reparte es este: con depuración activada Compose va mucho más lento.
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Misma firma en todas partes (local y GitHub Actions): así la actualización instala encima.
            signingConfig = if (rootProject.file("signing/rmusic-fija.keystore").exists()) signingConfigs.getByName("fija") else null
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests { isIncludeAndroidResources = true; isReturnDefaultValues = true } }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin", "kotlin-tooling-metadata.json", "/kotlin/**")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.media3:media3-exoplayer:1.9.4")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.4")
    implementation("androidx.media3:media3-session:1.9.4")
    implementation("androidx.media3:media3-ui:1.9.4")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:translate:17.0.3")          // traducir la letra: descarga el idioma y luego va sin internet

    // Vocal Studio: modelo TFLite + FFT de precisión simple.
    implementation("org.tensorflow:tensorflow-lite:2.17.0")
    implementation("org.tensorflow:tensorflow-lite-gpu:2.17.0")        // delegado de GPU: el modelo de voz esta pensado para correr ahi
    implementation("org.tensorflow:tensorflow-lite-gpu-api:2.17.0")
    implementation("com.github.wendykierp:JTransforms:3.2")
    implementation("com.google.android.gms:play-services-auth:21.4.0")   // inicio de sesión con Google + permiso de Drive (gratis)
    implementation("androidx.credentials:credentials:1.5.0")                      // Credential Manager: iniciar sesión con Google
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")                           // cliente HTTP para la API de Drive
    implementation("androidx.work:work-runtime-ktx:2.9.1")              // subidas en segundo plano
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")   // escuchar juntos: mensajes en tiempo real entre dos telefonos
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Solo para pruebas en el PC (no entran al APK): JUnit, Robolectric y las utilidades de prueba de Compose.
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("androidx.media3:media3-test-utils:1.9.4")
    testImplementation("androidx.media3:media3-test-utils-robolectric:1.9.4")
}
