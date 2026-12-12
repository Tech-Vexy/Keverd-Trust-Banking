import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val props = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun p(key: String) = props.getProperty(key, "")
fun supabasePublishableKey() = p("SUPABASE_PUBLISHABLE_KEY").ifBlank { p("SUPABASE_ANON_KEY") }
val releaseStoreFile = p("ANDROID_KEYSTORE_FILE")
val releaseStorePassword = p("ANDROID_KEYSTORE_PASSWORD")
val releaseKeyAlias = p("ANDROID_KEY_ALIAS")
val releaseKeyPassword = p("ANDROID_KEY_PASSWORD")
val supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
val requestedAbi = providers.gradleProperty("targetAbi").orNull
val targetAbis = if (requestedAbi == null) supportedAbis else listOf(requestedAbi)
require(targetAbis.all { it in supportedAbis }) {
    "targetAbi must be one of: ${supportedAbis.joinToString()}; received ${targetAbis.joinToString()}"
}

// The published 1.0.0 AAR contains an empty classes.jar. Compile the official
// sources artifact instead until Keverd publishes a working binary AAR.
val keverdSourceJar = configurations.create("keverdSourceJar") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
val keverdSourcesDir = layout.buildDirectory.dir("generated/keverd-sources")
val unpackKeverdSources = tasks.register<Copy>("unpackKeverdSources") {
    from({
        keverdSourceJar.resolve()
            .filter { it.name.endsWith("-sources.jar") }
            .map { zipTree(it) }
    })
    into(keverdSourcesDir)
    exclude("META-INF/MANIFEST.MF")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

android {
    namespace = "com.keverd.trustbanking"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.keverd.trustbanking"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "KEVERD_PUBLIC_KEY", "\"${p("KEVERD_PUBLIC_KEY")}\"")
        buildConfigField("String", "SUPABASE_URL", "\"${p("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${supabasePublishableKey()}\"")
        buildConfigField("String", "API_BASE_URL", "\"${p("API_BASE_URL")}\"")
    }
    signingConfigs {
        if (releaseStoreFile.isNotBlank()) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        getByName("release") {
            if (releaseStoreFile.isNotBlank()) signingConfig = signingConfigs.getByName("release")
        }
    }
    splits {
        abi {
            isEnable = true
            reset()
            include(*targetAbis.toTypedArray())
            isUniversalApk = true
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets.getByName("main").java.srcDir(keverdSourcesDir)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }

tasks.configureEach {
    if (name.startsWith("compile") && name.endsWith("Kotlin")) {
        dependsOn(unpackKeverdSources)
    }
}

dependencies {
    add(keverdSourceJar.name, "com.keverd:fraud-sdk:1.0.0:sources")
    implementation("com.keverd:fraud-sdk:1.0.0")
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
