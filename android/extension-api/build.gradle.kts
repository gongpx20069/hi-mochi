import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.parcelize")
}

abstract class GenerateExtensionToolAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun generate() {
        fileSystem.sync {
            into(outputDirectory)
            from(sourceDirectory) {
                include("mijia/definitions.json", "termux/definitions.json", "webdav/definitions.json", "workbuddy/definitions.json")
                into("extension_tools")
            }
        }
    }
}

val extensionToolSource = rootProject.layout.projectDirectory.dir("../agent_resource/tools/extensions")
val generateExtensionToolAssets = tasks.register<GenerateExtensionToolAssets>("generateExtensionToolAssets") {
    sourceDirectory.set(extensionToolSource)
    outputDirectory.set(layout.buildDirectory.dir("generated/extensionToolResources/assets"))
}

android {
    namespace = "com.example.mochi_extension"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        aidl = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        informational += "GradleDependency"
    }

    sourceSets.getByName("test").resources.srcDir(
        layout.buildDirectory.dir("generated/extensionToolResources").get().asFile,
    )
}

// AGP resolves test resource source directories without preserving their builtBy metadata.
tasks.matching { it.name.startsWith("process") && it.name.endsWith("UnitTestJavaRes") }.configureEach {
    dependsOn(generateExtensionToolAssets)
}

androidComponents.onVariants { variant ->
    val generateAssets = tasks.register<GenerateExtensionToolAssets>(
        "generate${variant.name.replaceFirstChar(Char::uppercaseChar)}ExtensionToolAssets",
    ) {
        sourceDirectory.set(extensionToolSource)
    }
    variant.sources.assets?.addGeneratedSourceDirectory(
        generateAssets,
        GenerateExtensionToolAssets::outputDirectory,
    )
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation("junit:junit:4.13.2")
}
