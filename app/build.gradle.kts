import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.com.minhasaude360"
    compileSdk = 36
    // AGP 8.5.2 não conhece o API 36 e cairia no build-tools mínimo (34.0.0,
    // não instalado); fixar no 36.0.0, já instalado no SDK.
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "br.com.minhasaude360"
        minSdk = 24
        targetSdk = 36
        versionCode = 11
        versionName = "1.0.10"

        // URL do aplicativo web (artifact estático "minha-saude-360deg-2",
        // publicado em link público em 26/11/2026). Desde a v1.0.1 o app
        // é EMBUTIDO em assets/app.html e carregado localmente; APP_URL
        // fica só como referência e não é mais carregada pela WebView,
        // EXCETO na migração de dados da v1.0.2 (MainActivity lê o
        // localStorage da origem antiga uma única vez, na primeira
        // abertura, e o grava na origem local).
        buildConfigField("String", "APP_URL", "\"https://muse.ai/s/minha-saude-360deg-2-xun6xd86h8xbqi/wyo6PUguEE6XFEvrFbLm-jXyjYiWc_66JXjTOFqwKwY\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        // Assinatura de release: o arquivo keystore.properties (na raiz
        // do projeto, NÃO versionado) é lido se existir. Sem ele, o
        // build de release usa a assinatura de debug (apenas para testes).
        // Crie-o com: bash scripts/gerar-chave-assinatura.sh
        create("release") {
            val keystorePropertiesFile = rootProject.file("keystore.properties")
            if (keystorePropertiesFile.exists()) {
                val keystoreProperties = Properties()
                keystoreProperties.load(FileInputStream(keystorePropertiesFile))
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile") ?: "minha-saude-360-upload.keystore")
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            } else {
                // Fallback apenas para builds locais de teste.
                storeFile = file("debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.webkit:webkit:1.12.1")

    // Leitura nativa do LevelDB do localStorage do WebView (v1.0.5):
    // org.iq80.leveldb:leveldb é o porte PURO EM JAVA do LevelDB (sem
    // código nativo — funciona em todas as ABIs do Android) e lê os
    // arquivos .log/.ldb no mesmo formato do LevelDB C++ do Chromium.
    // org.iq80.snappy:snappy é o descompressor Snappy puro em Java
    // usado por ele (o Snappy é opcional no POM do leveldb, por isso
    // é declarado aqui explicitamente; sem ele, blocos comprimidos
    // não seriam lidos). NÃO usar leveldbjni-all: as .so dele são
    // para Linux/macOS/Windows desktop, não para ABIs Android.
    implementation("org.iq80.leveldb:leveldb:0.12")
    implementation("org.iq80.snappy:snappy:0.4")
    // A guava 21.0 (transitiva do leveldb) embute ListenableFuture, que
    // duplica com o artefato listenablefuture:1.0 do AndroidX
    // (checkReleaseDuplicateClasses falha). Forçar uma guava moderna,
    // que já não embute essa classe (usa o artefato vazio
    // listenablefuture:9999.0-empty-to-avoid-conflict-with-guava).
    implementation("com.google.guava:guava:32.1.2-android")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
