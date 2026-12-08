plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.svaug.coupdebalai"
    compileSdk = 36   // Android 16

    defaultConfig {
        applicationId = "com.svaug.coupdebalai"
        // Android 11 minimum : c'est la version qui a introduit « l'accès à tous les fichiers »,
        // indispensable pour analyser tout le stockage du téléphone.
        minSdk = 30
        targetSdk = 36
        // ⚠️ À augmenter à CHAQUE mise à jour (versionCode +1, versionName au choix)
        versionCode = 1
        versionName = "1.0.0"
    }

    // Clé de signature fixe : indispensable pour installer une mise à jour
    // par-dessus l'ancienne version sans tout désinstaller.
    signingConfigs {
        create("release") {
            storeFile = file("coupdebalai.jks")
            storePassword = "coupdebalai"
            keyAlias = "coupdebalai"
            keyPassword = "coupdebalai"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true   // pour afficher la version dans « À propos »
    }

    // Lint = l'outil qui relit le code à la recherche de maladresses. On ne veut pas
    // qu'une simple remarque de sa part bloque la fabrication de l'APK.
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // RecyclerView : les listes et grilles qui ne créent que les lignes visibles à l'écran
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // Material : boutons, cases à cocher, panneaux qui montent du bas de l'écran
    implementation("com.google.android.material:material:1.12.0")
}
