import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ks = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "io.github.argoos"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.argoos"
        minSdk = 24
        targetSdk = 34
        versionCode = 34
        versionName = "0.9.16"
        buildConfigField("String", "UPDATE_REPO", "\"backup7856q-netizen/argo-launcher\"")
    }

    signingConfigs {
        create("release") {
            if (ks.isNotEmpty()) {
                storeFile = rootProject.file(ks.getProperty("storeFile"))
                storePassword = ks.getProperty("storePassword")
                keyAlias = ks.getProperty("keyAlias")
                keyPassword = ks.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // A tela da launcher é a mesma página do simulador (pasta web/ do repositório).
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/webassets"))
    androidResources { noCompress += listOf("json", "js") }
}

val copyWeb by tasks.registering(Sync::class) {
    from(rootProject.file("../web"))
    into(layout.buildDirectory.dir("generated/webassets/web"))
    // Modelo "basic" antigo não é usado (o Básico desenha o hatch simples); o decodificador JS só serve no navegador
    exclude("argo-model-basic.json", "draco/draco_decoder.js")
}
tasks.named("preBuild") { dependsOn(copyWeb) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.zxing:core:3.5.3")
}
