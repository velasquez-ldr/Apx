plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.velasquez_ldr.apx"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.velasquez_ldr.apx"
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
            // El contenedor queda ligado a la firma de Apx: si cambia, no se puede actualizar
            // sin borrar el contenedor. Por eso el release usa la misma clave que el debug.
            // Para publicar en Play Store habrá que crear una clave propia (y recrear el contenedor).
            signingConfig = signingConfigs.getByName("debug")
            // Solo ARM de 64 bits (todos los teléfonos actuales): el APK pasa de ~32 MB a ~10 MB.
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.libadb)
    implementation(libs.conscrypt)
    implementation(libs.bouncycastle.pkix)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}