import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val mochiVersionName = providers.gradleProperty("mochiVersionName").orElse("1.0.1").get()
val patch = requireNotNull(Regex("""1\.0\.([1-9]\d*)""").matchEntire(mochiVersionName)).groupValues[1].toInt()

android {
    namespace = "com.example.mochi_headset"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.example.mochi_pet.extension.headset"
        minSdk = 26
        targetSdk = 37
        versionCode = 10_000 + patch
        versionName = mochiVersionName
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    val signingFile = rootProject.file("signing.properties")
    if (signingFile.exists()) {
        val properties = Properties().apply { signingFile.inputStream().use(::load) }
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(properties.getProperty("storeFile"))
                storePassword = properties.getProperty("storePassword")
                keyAlias = properties.getProperty("keyAlias")
                keyPassword = properties.getProperty("keyPassword")
            }
        }
        buildTypes.named("release") { signingConfig = signingConfigs.getByName("release") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    buildFeatures { compose = true }
    bundle { language { enableSplit = false } }
    lint {
        abortOnError = true
        warningsAsErrors = true
        informational += "GradleDependency"
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":extension-api"))
    implementation(project(":extension-ui"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
