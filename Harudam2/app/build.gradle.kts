import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.net.URI
import java.security.MessageDigest


plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.google.gms.google-services")
}

abstract class PreparePlaceCatalog : DefaultTask() {
    @get:Input abstract val archiveUrl: Property<String>
    @get:Input abstract val archiveSha256: Property<String>
    @get:Input @get:Optional abstract val localArchive: Property<String>
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty

    @TaskAction fun prepare() {
        val target = assetsDirectory.file("places/catalog.zip").get().asFile
        target.parentFile.mkdirs()
        val temporary = File(target.parentFile, "catalog.download")
        try {
            val source = localArchive.orNull?.let { File(it).inputStream() } ?: run {
                val connection = URI(archiveUrl.get()).toURL().openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 120_000
                }
                connection.getInputStream()
            }
            val digest = MessageDigest.getInstance("SHA-256")
            source.buffered().use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual == archiveSha256.get()) { "Place catalog checksum mismatch; build stopped." }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }
}

val preparePlaceCatalog = tasks.register<PreparePlaceCatalog>("preparePlaceCatalog") {
    archiveUrl.set("https://github.com/GAHYEON06/Harudam/releases/download/places-20260930/Harudam-places-KR-20260930.zip")
    archiveSha256.set("77981bde1e57266df6435c6a81b2e06dcb89d9e4f0ee53b803bb9dbed24c25b4")
    localArchive.set(providers.gradleProperty("placeCatalogArchive"))
    assetsDirectory.set(layout.buildDirectory.dir("generated/placeCatalogAssets"))
}
tasks.named("preBuild") { dependsOn(preparePlaceCatalog) }

android {
    namespace = "edu.sswu.harudam"
    androidResources { noCompress += "zip" }
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "edu.sswu.harudam"
        minSdk = 24
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "boolean",
            "USE_FIREBASE_EMULATORS",
            providers.gradleProperty("useFirebaseEmulators")
                .orElse("false")
                .get()
                .toBoolean()
                .toString()
        )

        buildConfigField(
            "String",
            "FIREBASE_EMULATOR_HOST",
            "\"${providers.gradleProperty("firebaseEmulatorHost").orElse("10.0.2.2").get()}\""
        )
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true

    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(preparePlaceCatalog) { it.assetsDirectory }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation(platform("com.google.firebase:firebase-bom:34.0.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")

    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.retrofit2:converter-gson:3.0.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    annotationProcessor("androidx.room:room-compiler:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
