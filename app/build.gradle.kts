import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.okami.luma"
    compileSdk {
        version = release(37)
    }

    // Variante de demostración (solo debug): datos ficticios y bóveda sin autenticación para revisar la UI.
    val demoVault = providers.gradleProperty("luma.demo").orNull == "true"
    defaultConfig {
        // Las pruebas en un teléfono personal deben usar otro sandbox y nunca desinstalar la app real.
        applicationId = if (providers.gradleProperty("luma.validation").orNull == "true" || demoVault)
            "dev.okami.luma.validation" else "dev.okami.luma"
        manifestPlaceholders["appLabel"] = if (demoVault) "Luma validation" else "@string/app_name"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Clave de subida a Google Play: vive fuera del repositorio y signing.properties (ignorado por git) dice
    // dónde. Sin ese archivo, como en CI, el bundle de release sale sin firmar.
    val signingFile = rootProject.layout.projectDirectory.file("signing.properties")
    val uploadSigning = providers.fileContents(signingFile).asText.orNull?.let { text ->
        val values = Properties().apply { load(text.reader()) }
        // Falta de datos: se avisa por el nombre de la propiedad, nunca con su valor.
        fun required(name: String) = requireNotNull(values.getProperty(name)?.takeIf(String::isNotBlank)) { "signing.properties: falta $name" }
        signingConfigs.create("upload") {
            storeFile = rootProject.file(required("storeFile"))
            storePassword = required("storePassword")
            keyAlias = required("keyAlias")
            // Un almacén PKCS12 usa la misma contraseña para la clave.
            keyPassword = storePassword
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "DEMO_VAULT", demoVault.toString())
        }
        release {
            // La versión para usuarios nunca omite la autenticación ni siembra datos.
            buildConfigField("boolean", "DEMO_VAULT", "false")
            isDebuggable = false
            signingConfig = uploadSigning
            optimization {
                enable = true
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    bundle {
        // Con todos los idiomas dentro, cambiar el de Luma en los ajustes de Android no necesita internet.
        language { enableSplit = false }
    }
    lint {
        // Una traducción que pierde un hueco (%1$s) dejaría la frase sin su importe o su fecha.
        error += "StringFormatCount"
    }
    androidResources {
        // Android ofrece elegir el idioma de Luma en sus ajustes (desde Android 13) a partir de las carpetas values-xx.
        generateLocaleConfig = true
        // Solo los idiomas traducidos: los textos de las librerías no deben salir en otro.
        localeFilters += "en"
        localeFilters += file("src/main/res").list().orEmpty().mapNotNull { Regex("values-([a-z]{2}(?:-r[A-Z]{2})?)").matchEntire(it)?.groupValues?.get(1) }
    }
    sourceSets {
        // La política de privacidad que se publica en la web es la misma que enseña la app.
        getByName("main").assets.directories.add("$rootDir/docs/privacy")
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
        // Batería del asistente: se puntúa con tests JVM y se ejecuta en el teléfono; nunca entra en la app.
        getByName("test").kotlin.directories.add("src/assistantEval/java")
        getByName("androidTest").kotlin.directories.add("src/assistantEval/java")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Biometric 1.1 arrastra Fragment 1.2: Activity Result requiere una versión compatible explícita.
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.room.paging)
    implementation(libs.sqlcipher)
    implementation(libs.androidx.biometric)
    // Motor local del asistente (Gemma 4 E2B); sin red: el modelo lo elige el usuario desde un archivo.
    implementation(libs.litertlm.android)
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.kotlinx.coroutines.android)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    constraints {
        // Room Testing 2.8.4 necesita serialization 1.8.1 y las pruebas usan el core que lleva la app
        // instalada: con 1.7.3 fallan las de migración (AbstractMethodError). Solo debug; release no cambia.
        debugImplementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.8.1")
        debugImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    }
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
