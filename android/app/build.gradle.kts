import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Kept out of git. See "Connecting Strava and Google Drive" in the README.
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.strengthlogger.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        // Must match companionApp.android.apps in watch/package.json.
        applicationId = "com.strengthlogger.app"
        minSdk = 30  // for SQLite's VACUUM INTO
        targetSdk = 36
        versionCode = 47
        versionName = "0.30.0"
        for ((field, key) in listOf("STRAVA_CLIENT_ID" to "strava.clientId", "STRAVA_CLIENT_SECRET" to "strava.clientSecret")) {
            buildConfigField("String", field, "\"${local.getProperty(key, "").trim()}\"")
        }
    }
    buildTypes {
        // Debug-signed, as it is only sideloaded. Compose is far smoother than in a debug build.
        release { signingConfig = signingConfigs.getByName("debug") }
    }
    // For MigrationTest. Unit tests read the debug build's assets.
    sourceSets["debug"].assets.srcDir("$projectDir/schemas")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // templates.txt in here is built into the app. Kept out of git, as it is personal.
    androidResources.ignoreAssetsPatterns += "!*.csv"
    sourceSets["main"].assets.srcDir(rootProject.file("templates"))
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

/** Makes the guesses at the reps left and at how hard a climb was, which the watch compiles as C, a class here. */
abstract class SharedCode : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val code: ConfigurableFileCollection
    @get:OutputDirectory abstract val into: DirectoryProperty

    @TaskAction fun write() {
        into.file("com/strengthlogger/app/data/RepsLeft.java").get().asFile.apply { parentFile.mkdirs() }.writeText("""
            |package com.strengthlogger.app.data;
            |final class RepsLeft {
            |static final int LEFT_MAX = EntitiesKt.MORE_REPS_LEFT, LEFT_UNKNOWN = 15;
            |static int guess(int weight, int best, int reps) { return guess_reps_left(weight, best, reps); }
            |static Effort effort(boolean boulder, int rank, int best) { return Effort.values()[guess_effort(boulder ? 1 : 0, rank, best)]; }
            |""".trimMargin() + code.joinToString("\n") { it.readText() } + "}\n")
    }
}
val sharedCode = tasks.register<SharedCode>("sharedCode") { code.from(rootProject.file("../shared/guess_reps_left.c"), rootProject.file("../shared/guess_effort.c")) }
androidComponents.onVariants { it.sources.java!!.addGeneratedSourceDirectory(sharedCode, SharedCode::into) }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("com.google.android.gms:play-services-auth:21.6.0")
    // 1.1+ needs Kotlin 2.2 or newer, and 1.3+ also needs compileSdk 37.
    implementation("io.rebble.pebblekit2:client:1.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.room:room-testing:2.7.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
