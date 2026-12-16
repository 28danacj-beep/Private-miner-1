plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.ana.privateminer"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.ana.privateminer"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        // Clave fija de PRUEBAS: permite actualizar el APK sin desinstalar. No sirve para publicar en tiendas.
        getByName("debug") {
            storeFile = file("debug.keystore"); storePassword = "android"
            keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    // XMRig se empaqueta como libxmrig.so y debe extraerse al instalar para poder ejecutarse
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
