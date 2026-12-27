package com.example.bridge

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.WorkspaceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class GeneratedAndroidProject(
    val slug: String,
    val appTitle: String,
    val relativeDir: String,
    val filesWritten: List<String>,
    val zipFile: File,
)

/**
 * Generates a REAL, complete Kotlin + Jetpack Compose Android Gradle project inside
 * filesDir/python/proyectos_android/<slug>/ including a working GitHub Actions APK
 * build workflow, and packages it as a shareable .zip file.
 */
class AndroidProjectBuilder(
    private val context: Context,
    private val workspace: WorkspaceRepository,
    private val brain: AiBrain,
) {

    suspend fun createProject(
        appTitle: String,
        description: String,
    ): Result<GeneratedAndroidProject> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanTitle = appTitle.trim().take(28).ifBlank { "MiApp" }
            val slug = cleanTitle.lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "mi_app" }
            val packageName = "com.usuario.$slug"
            val relativeDir = "proyectos_android/$slug"
            val projectRoot = File(workspace.workspaceRoot, relativeDir)
            projectRoot.mkdirs()

            // Generate real MainActivity.kt via Gemini (qualityChat)
            val generatedActivity = brain.generateAndroidMainActivityCode(
                appTitle = cleanTitle,
                packageName = packageName,
                description = description,
            ).ifBlank { fallbackMainActivity(cleanTitle, packageName, description) }

            val files = linkedMapOf(
                "settings.gradle.kts" to settingsGradle(cleanTitle),
                "build.gradle.kts" to rootBuildGradle(),
                "gradle.properties" to gradleProperties(),
                "app/build.gradle.kts" to appBuildGradle(packageName),
                "app/src/main/AndroidManifest.xml" to androidManifest(),
                "app/src/main/res/values/strings.xml" to stringsXml(cleanTitle),
                "app/src/main/res/values/themes.xml" to themesXml(),
                "app/src/main/java/com/usuario/$slug/MainActivity.kt" to generatedActivity,
                ".github/workflows/build_apk.yml" to githubActionsApkWorkflow(slug),
                "README_COMPILAR.md" to readmeCompilar(cleanTitle, slug, packageName, description),
            )

            val writtenPaths = mutableListOf<String>()
            files.forEach { (relPath, content) ->
                val target = File(projectRoot, relPath)
                target.parentFile?.mkdirs()
                target.writeText(content, Charsets.UTF_8)
                writtenPaths.add("$relativeDir/$relPath")
            }

            val zipDir = File(context.cacheDir, "apks").apply { mkdirs() }
            val zipFile = File(zipDir, "${slug}_android_project.zip")
            zipDirectory(projectRoot, zipFile)

            GeneratedAndroidProject(
                slug = slug,
                appTitle = cleanTitle,
                relativeDir = relativeDir,
                filesWritten = writtenPaths,
                zipFile = zipFile,
            )
        }
    }

    fun shareZipFile(zipFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, zipFile.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(shareIntent, "Exportar proyecto Android (.zip)").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun exportExistingProjectZip(slug: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = slug.trim().replace("/", "").replace("..", "")
            val projectRoot = File(workspace.workspaceRoot, "proyectos_android/$clean")
            require(projectRoot.exists() && projectRoot.isDirectory) {
                "No encontré el proyecto $clean"
            }
            val zipDir = File(context.cacheDir, "apks").apply { mkdirs() }
            val zipFile = File(zipDir, "${clean}_android_project.zip")
            zipDirectory(projectRoot, zipFile)
            zipFile
        }
    }

    fun listGeneratedProjectSlugs(): List<String> {
        val root = File(workspace.workspaceRoot, "proyectos_android")
        if (!root.exists() || !root.isDirectory) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            ?.map { it.name }
            .orEmpty()
    }

    private fun zipDirectory(sourceDir: File, destZip: File) {
        ZipOutputStream(FileOutputStream(destZip)).use { zos ->
            sourceDir.walkTopDown()
                .filter { it.isFile }
                .forEach { file ->
                    val entryName = file.relativeTo(sourceDir).invariantSeparatorsPath
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { input -> input.copyTo(zos) }
                    zos.closeEntry()
                }
        }
    }

    private fun settingsGradle(appTitle: String) = """
        pluginManagement {
            repositories {
                google()
                mavenCentral()
                gradlePluginPortal()
            }
        }
        dependencyResolutionManagement {
            repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
            repositories {
                google()
                mavenCentral()
            }
        }
        rootProject.name = "${appTitle.replace("\"", "")}"
        include(":app")
    """.trimIndent() + "\n"

    private fun rootBuildGradle() = """
        plugins {
            id("com.android.application") version "8.7.3" apply false
            id("org.jetbrains.kotlin.android") version "2.0.21" apply false
            id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
        }
    """.trimIndent() + "\n"

    private fun gradleProperties() = """
        org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
        android.useAndroidX=true
        kotlin.code.style=official
        android.nonTransitiveRClass=true
    """.trimIndent() + "\n"

    private fun appBuildGradle(packageName: String) = """
        plugins {
            id("com.android.application")
            id("org.jetbrains.kotlin.android")
            id("org.jetbrains.kotlin.plugin.compose")
        }

        android {
            namespace = "$packageName"
            compileSdk = 35

            defaultConfig {
                applicationId = "$packageName"
                minSdk = 24
                targetSdk = 35
                versionCode = 1
                versionName = "1.0"
            }

            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            kotlinOptions {
                jvmTarget = "17"
            }
            buildFeatures {
                compose = true
            }
        }

        dependencies {
            implementation(platform("androidx.compose:compose-bom:2024.12.01"))
            implementation("androidx.core:core-ktx:1.15.0")
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("androidx.compose.ui:ui")
            implementation("androidx.compose.ui:ui-tooling-preview")
            implementation("androidx.compose.material3:material3")
            implementation("androidx.compose.material:material-icons-extended")
        }
    """.trimIndent() + "\n"

    private fun androidManifest() = """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <uses-permission android:name="android.permission.INTERNET" />

            <application
                android:allowBackup="true"
                android:label="@string/app_name"
                android:supportsRtl="true"
                android:theme="@style/Theme.App">
                <activity
                    android:name=".MainActivity"
                    android:exported="true"
                    android:windowSoftInputMode="adjustResize">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN" />
                        <category android:name="android.intent.category.LAUNCHER" />
                    </intent-filter>
                </activity>
            </application>
        </manifest>
    """.trimIndent() + "\n"

    private fun stringsXml(appTitle: String) = """
        <resources>
            <string name="app_name">${appTitle.replace("<", "").replace(">", "").replace("&", "&amp;")}</string>
        </resources>
    """.trimIndent() + "\n"

    private fun themesXml() = """
        <resources>
            <style name="Theme.App" parent="android:Theme.Material.Light.NoActionBar" />
        </resources>
    """.trimIndent() + "\n"

    private fun githubActionsApkWorkflow(slug: String) = """
        name: Compilar APK ($slug)

        on:
          workflow_dispatch:
          push:
            branches: [ "main" ]

        jobs:
          build-apk:
            runs-on: ubuntu-latest
            steps:
              - name: Checkout
                uses: actions/checkout@v4

              - name: Configurar JDK 17
                uses: actions/setup-java@v4
                with:
                  distribution: temurin
                  java-version: 17

              - name: Configurar Gradle
                uses: gradle/actions/setup-gradle@v4
                with:
                  gradle-version: 8.10.2

              - name: Compilar APK Debug
                run: gradle assembleDebug

              - name: Subir APK compilada
                uses: actions/upload-artifact@v4
                with:
                  name: ${slug}-debug-apk
                  path: app/build/outputs/apk/debug/app-debug.apk
    """.trimIndent() + "\n"

    private fun readmeCompilar(title: String, slug: String, pkg: String, desc: String) = """
        # $title (`$pkg`)

        Descripción: $desc

        ## Cómo compilar e instalar la APK real
        1. **En la nube (GitHub Actions - recomendado):**
           - Sube este proyecto (o compártelo en `.zip` desde Agente → Compilador APK) a un repositorio de GitHub.
           - El archivo `.github/workflows/build_apk.yml` ya está incluido: compila `app-debug.apk` automáticamente con JDK 17 + Android SDK + Gradle.
           - Descarga el artefacto `$slug-debug-apk` e instálalo desde **Agente → Permisos del sistema → Instalar APK**.
        2. **En Android Studio:**
           - Abre esta carpeta y pulsa **Build → Build APK(s)**.
        3. **Edición directa en el móvil:**
           - Todos los archivos están en Inicio → carpeta `proyectos_android` o `$slug`.
    """.trimIndent() + "\n"

    private fun fallbackMainActivity(title: String, pkg: String, desc: String) = """
        package $pkg

        import android.os.Bundle
        import androidx.activity.ComponentActivity
        import androidx.activity.compose.setContent
        import androidx.activity.enableEdgeToEdge
        import androidx.compose.foundation.layout.*
        import androidx.compose.material3.*
        import androidx.compose.runtime.*
        import androidx.compose.ui.Alignment
        import androidx.compose.ui.Modifier
        import androidx.compose.ui.unit.dp

        class MainActivity : ComponentActivity() {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                enableEdgeToEdge()
                setContent {
                    MaterialTheme {
                        Surface(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("$title", style = MaterialTheme.typography.headlineMedium)
                                Spacer(Modifier.height(12.dp))
                                Text("${desc.replace("\"", "'")}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    """.trimIndent() + "\n"
}
