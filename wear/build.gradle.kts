import org.gradle.api.tasks.Exec
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.process.CommandLineArgumentProvider

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

abstract class GenerateWearNoticesTask : Exec() {
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
}

val phoneBuild = providers.fileContents(rootProject.layout.projectDirectory.file("app/build.gradle.kts")).asText.get()
val releaseStore = providers.environmentVariable("CP_RELEASE_STORE_FILE").orNull
val releasePassword = providers.environmentVariable("CP_RELEASE_STORE_PASSWORD").orNull
val releaseAlias = providers.environmentVariable("CP_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("CP_RELEASE_KEY_PASSWORD").orNull?.takeIf(String::isNotBlank)
val credentials = listOf(releaseStore, releasePassword, releaseAlias)
val signingConfigured = credentials.all { !it.isNullOrBlank() }
require(signingConfigured || (credentials.all { it == null } && releaseKeyPassword == null)) {
    "Set CP_RELEASE_STORE_FILE, CP_RELEASE_STORE_PASSWORD, and CP_RELEASE_KEY_ALIAS together."
}

android {
    namespace = "pt.cpcompanion.wear"
    compileSdk = 37
    compileSdkMinor = 2
    defaultConfig {
        applicationId = "pt.cpcompanion"
        minSdk = 30
        targetSdk = 37
        versionCode = Regex("versionCode = (\\d+)").find(phoneBuild)!!.groupValues[1].toInt()
        versionName = Regex("versionName = \"([^\"]+)\"").find(phoneBuild)!!.groupValues[1]
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (signingConfigured) create("release") {
            storeFile = file(requireNotNull(releaseStore))
            storePassword = releasePassword
            keyAlias = releaseAlias
            keyPassword = releaseKeyPassword ?: releasePassword
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.merges += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES")
    }
    lint { abortOnError = true }
}

tasks.register("exportReleaseDependencies") {
    inputs.files(configurations.named("releaseRuntimeClasspath"))
    val output = layout.buildDirectory.file("reports/release-dependencies.tsv")
    outputs.file(output)
    doLast {
        val artifacts = configurations.getByName("releaseRuntimeClasspath").resolvedConfiguration.resolvedArtifacts
        output.get().asFile.apply {
            parentFile.mkdirs()
            writeText(artifacts.filter { it.moduleVersion.id.group != rootProject.name }.map {
                "${it.moduleVersion.id}\t${it.file.absolutePath}"
            }.sorted().joinToString("\n", postfix = "\n"))
        }
    }
}

val notices = tasks.register<GenerateWearNoticesTask>("generateThirdPartyNotices") {
    val report = layout.buildDirectory.file("reports/release-dependencies.tsv")
    outputDirectory.set(layout.buildDirectory.dir("generated/third-party-notices/assets"))
    dependsOn("exportReleaseDependencies")
    inputs.file(report)
    inputs.files(configurations.getByName("releaseRuntimeClasspath"))
    inputs.files(rootProject.file("tools/generate_notices.py"), rootProject.file("docs/third-party/dependencies.json"))
    commandLine("python3", rootProject.file("tools/generate_notices.py").absolutePath)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf("--dependencies", report.get().asFile.absolutePath,
            "--output", outputDirectory.file("third-party-notices.txt").get().asFile.absolutePath)
    })
}
androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(notices, GenerateWearNoticesTask::outputDirectory)
    }
}

dependencies {
    implementation(project(":wear-shared"))
    implementation(libs.play.services.wearable)
    constraints {
        implementation(libs.androidx.fragment) {
            because("Notification permission requests require a current Activity Result compatible Fragment runtime")
        }
    }
    implementation(libs.androidx.wear.phone.interactions)
    implementation(libs.androidx.wear.ongoing)
    implementation(libs.androidx.wear.compose.material3)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    // Compose's transitive Espresso is too old for API 37 input injection.
    androidTestImplementation(libs.androidx.test.espresso.core)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
