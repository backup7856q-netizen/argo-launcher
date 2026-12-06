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
    namespace = "io.github.ceratoos"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.ceratoos"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "UPDATE_REPO", "\"backup7856q-netizen/argo-launcher\"")
        buildConfigField("String", "UPDATE_BRANCH", "\"cerato\"")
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
    from(rootProject.file("../web")) {
        // o mapa completo do RS (web/mapa, só para testes no simulador) não vai dentro do APK
        exclude("mapa", "mapa/**", "mapa.off/**")
    }
    into(layout.buildDirectory.dir("generated/webassets/web"))
}
tasks.named("preBuild") { dependsOn(copyWeb) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
}
