package com.example.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val TAG = "WorkspaceRepository"
private const val ROOT_DIR_NAME = "python"
val DEFAULT_PROHIBIDO = listOf("os", "sys", "subprocess", "shutil", "socket", "eval", "exec", "open", "__import__")

class WorkspaceRepository(private val context: Context) {

    val workspaceRoot: File
        get() = File(context.filesDir, ROOT_DIR_NAME)

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        val marker = File(workspaceRoot, ".seeded_v5")
        if (!marker.exists()) {
            // Copy missing asset files without overwriting user-edited files
            copyAssetsIfMissing(ROOT_DIR_NAME, workspaceRoot)
            File(workspaceRoot, "herramientas").mkdirs()
            File(workspaceRoot, "habilidades").mkdirs()
            File(workspaceRoot, "taller").mkdirs()
            File(workspaceRoot, "datos").mkdirs()
            File(workspaceRoot, "modelo_local").mkdirs()

            // Refresh legacy or jargon-heavy agente.md while preserving user's personal notes
            val specFile = File(workspaceRoot, "agente.md")
            val existing = if (specFile.exists()) specFile.readText(Charsets.UTF_8) else ""
            if (existing.isBlank() ||
                existing.contains("Nunca inventes datos ni resultados de internet") ||
                existing.contains("gemini-nano-banana-2.1") ||
                existing.contains("memoria.db")
            ) {
                val freshAsset = runCatching {
                    context.assets.open("$ROOT_DIR_NAME/agente.md").bufferedReader().use { it.readText() }
                }.getOrNull()
                if (!freshAsset.isNullOrBlank()) {
                    val notesIdx = existing.indexOf("## Notas personales")
                    val customNotes = if (notesIdx >= 0) {
                        existing.substring(notesIdx).trim()
                    } else null
                    val merged = if (customNotes != null && freshAsset.contains("## Notas personales")) {
                        freshAsset.substringBefore("## Notas personales") + customNotes + "\n"
                    } else {
                        freshAsset
                    }
                    specFile.writeText(merged, Charsets.UTF_8)
                }
            }

            marker.writeText("ok")
            Log.d(TAG, "Ensured v5 python workspace with agente.md at ${workspaceRoot.absolutePath}")
        }
    }

    private fun copyAssetsIfMissing(assetPath: String, destDir: File) {
        val assets = context.assets
        val entries = assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            if (!destDir.exists()) {
                destDir.parentFile?.mkdirs()
                assets.open(assetPath).use { input ->
                    destDir.outputStream().use { output -> input.copyTo(output) }
                }
            }
            return
        }
        destDir.mkdirs()
        for (entry in entries) {
            copyAssetsIfMissing("$assetPath/$entry", File(destDir, entry))
        }
    }

    suspend fun readAgentSpec(): String = withContext(Dispatchers.IO) {
        ensureSeeded()
        val file = File(workspaceRoot, "agente.md")
        if (file.exists() && file.isFile) file.readText(Charsets.UTF_8) else ""
    }

    suspend fun appendAgentRule(rule: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureSeeded()
            val file = File(workspaceRoot, "agente.md")
            val current = if (file.exists()) file.readText(Charsets.UTF_8) else "# Agente\n"
            val bullet = "- ${rule.trim().removePrefix("-").trim()}"
            val updated = if (current.contains("## Notas personales")) {
                current.replace("## Notas personales", "$bullet\n\n## Notas personales")
            } else {
                "$current\n$bullet\n"
            }
            file.writeText(updated, Charsets.UTF_8)
            Unit
        }
    }

    suspend fun readBlockedRules(): List<String> = withContext(Dispatchers.IO) {
        ensureSeeded()
        val file = File(workspaceRoot, "taller/probador.py")
        if (!file.exists()) return@withContext DEFAULT_PROHIBIDO
        val content = file.readText(Charsets.UTF_8)
        val match = Regex("PROHIBIDO\\s*=\\s*\\[([^\\]]*)\\]").find(content)
            ?: return@withContext DEFAULT_PROHIBIDO
        Regex("\"([^\"]+)\"|'([^']+)'")
            .findAll(match.groupValues[1])
            .map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    suspend fun updateBlockedRules(addItems: List<String>, removeItems: List<String>): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureSeeded()
                val file = File(workspaceRoot, "taller/probador.py")
                val currentList = readBlockedRules().toMutableList()
                removeItems.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { rem ->
                    currentList.removeAll { it.equals(rem, ignoreCase = true) }
                }
                addItems.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add ->
                    if (currentList.none { it.equals(add, ignoreCase = true) }) {
                        currentList.add(add)
                    }
                }
                val newLine = "PROHIBIDO = [${currentList.joinToString(", ") { "\"$it\"" }}]"
                val currentCode = if (file.exists()) {
                    file.readText(Charsets.UTF_8)
                } else {
                    "import ast\n\n$newLine\n"
                }
                val updated = if (Regex("PROHIBIDO\\s*=\\s*\\[[^\\]]*\\]").containsMatchIn(currentCode)) {
                    currentCode.replace(Regex("PROHIBIDO\\s*=\\s*\\[[^\\]]*\\]"), newLine)
                } else {
                    "$newLine\n\n$currentCode"
                }
                file.parentFile?.mkdirs()
                file.writeText(updated, Charsets.UTF_8)
                currentList
            }
        }

    suspend fun listFolders(newSkillHighlight: Boolean = false): List<AgentFolder> =
        withContext(Dispatchers.IO) {
            ensureSeeded()
            val learnedSkills = listFilesSync("habilidades")
                .filter { it.name.endsWith(".py") && it.name != "__init__.py" }

            val base = defaultFolders().map { folder ->
                val files = listFilesSync(folder.relativePath)
                val badge = when (folder.id) {
                    "habilidades" -> newSkillHighlight || learnedSkills.isNotEmpty()
                    "taller" -> files.any { it.name != "__init__.py" && it.name != "creador.py" && it.name != "probador.py" }
                    else -> false
                }
                val count = if (folder.id == "agente_md") 1 else files.size
                folder.copy(fileCount = count, hasBadge = badge)
            }

            // Every new .py file in habilidades/ appears directly on Home as an unlabeled pastel folder
            val skillFolders = learnedSkills.mapIndexed { idx, file ->
                val palette = FolderPalette.entries[(idx + 2) % FolderPalette.entries.size]
                AgentFolder(
                    id = "skill_${file.name}",
                    displayName = file.name.removeSuffix(".py"),
                    relativePath = "habilidades",
                    subtitle = "habilidades/${file.name}",
                    palette = palette,
                    fileCount = 1,
                    hasBadge = true,
                    focusFileName = file.name,
                )
            }

            // Every generated Android project under proyectos_android/ appears directly on Home
            val androidRoot = File(workspaceRoot, "proyectos_android")
            val androidProjectDirs = if (androidRoot.exists() && androidRoot.isDirectory) {
                androidRoot.listFiles()
                    ?.filter { it.isDirectory && !it.name.startsWith(".") }
                    ?.sortedBy { it.name.lowercase() }
                    .orEmpty()
            } else emptyList()
            val androidFolders = androidProjectDirs.mapIndexed { idx, dir ->
                val relPath = "proyectos_android/${dir.name}"
                val palette = FolderPalette.entries[(idx + 4) % FolderPalette.entries.size]
                AgentFolder(
                    id = "android_${dir.name}",
                    displayName = dir.name,
                    relativePath = relPath,
                    subtitle = "App Android (Gradle/Compose)",
                    palette = palette,
                    fileCount = listFilesSync(relPath).size,
                    hasBadge = true,
                )
            }

            // Include any custom folders created by the user
            val knownIds = base.map { it.relativePath }.toSet() + "proyectos_android"
            val customDirs = workspaceRoot.listFiles()
                ?.filter { it.isDirectory && it.name !in knownIds }
                ?.sortedBy { it.name }
                .orEmpty()
            val customFolders = customDirs.mapIndexed { idx, dir ->
                val palette = FolderPalette.entries[idx % FolderPalette.entries.size]
                AgentFolder(
                    id = "custom_${dir.name}",
                    displayName = dir.name,
                    relativePath = dir.name,
                    subtitle = "Carpeta personalizada",
                    palette = palette,
                    fileCount = listFilesSync(dir.name).size,
                )
            }
            base + skillFolders + androidFolders + customFolders
        }

    suspend fun listFilesInFolder(relativePath: String): List<WorkspaceFile> =
        withContext(Dispatchers.IO) {
            ensureSeeded()
            listFilesSync(relativePath)
        }

    private fun listFilesSync(relativePath: String): List<WorkspaceFile> {
        val dir = if (relativePath.isBlank()) workspaceRoot else File(workspaceRoot, relativePath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        if (relativePath.startsWith("proyectos_android")) {
            return dir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".") }
                .sortedBy { it.relativeTo(dir).invariantSeparatorsPath.lowercase() }
                .map { file ->
                    val nestedRel = file.relativeTo(dir).invariantSeparatorsPath
                    WorkspaceFile(
                        name = nestedRel,
                        relativePath = "$relativePath/$nestedRel",
                        content = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault(""),
                        sizeBytes = file.length(),
                        lastModifiedMs = file.lastModified(),
                    )
                }
                .toList()
        }
        return dir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            ?.map { file ->
                WorkspaceFile(
                    name = file.name,
                    relativePath = if (relativePath.isBlank()) file.name else "$relativePath/${file.name}",
                    content = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault(""),
                    sizeBytes = file.length(),
                    lastModifiedMs = file.lastModified(),
                )
            }
            .orEmpty()
    }

    suspend fun saveFile(relativePath: String, content: String): Result<WorkspaceFile> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureSeeded()
                val sanitized = sanitizeRelativePath(relativePath)
                val target = File(workspaceRoot, sanitized)
                target.parentFile?.mkdirs()
                target.writeText(content, Charsets.UTF_8)
                WorkspaceFile(
                    name = target.name,
                    relativePath = sanitized,
                    content = content,
                    sizeBytes = target.length(),
                    lastModifiedMs = target.lastModified(),
                )
            }
        }

    suspend fun readFile(relativePath: String): String? = withContext(Dispatchers.IO) {
        ensureSeeded()
        val target = File(workspaceRoot, sanitizeRelativePath(relativePath))
        if (target.exists() && target.isFile) target.readText(Charsets.UTF_8) else null
    }

    suspend fun createFile(folderRelativePath: String, fileName: String, content: String = ""): Result<WorkspaceFile> {
        val cleanName = fileName.trim().replace("/", "_").replace("..", "")
        require(cleanName.isNotEmpty()) { "Nombre de archivo inválido" }
        val fullPath = if (folderRelativePath.isBlank()) cleanName else "$folderRelativePath/$cleanName"
        return saveFile(fullPath, content)
    }

    suspend fun createFolder(folderName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = folderName.trim().replace("/", "_").replace("..", "")
            require(clean.isNotEmpty()) { "Nombre de carpeta inválido" }
            File(workspaceRoot, clean).mkdirs()
            Unit
        }
    }

    suspend fun deleteFile(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val target = File(workspaceRoot, sanitizeRelativePath(relativePath))
        if (target.exists() && target.isFile) target.delete() else false
    }

    suspend fun promoteWorkshopToolToSkills(fileName: String): Result<WorkspaceFile> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureSeeded()
                val cleanName = fileName.trim().replace("/", "_").let {
                    if (it.endsWith(".py")) it else "$it.py"
                }
                val source = File(workspaceRoot, "taller/$cleanName")
                val dest = File(workspaceRoot, "habilidades/$cleanName")
                val code = if (source.exists()) {
                    val content = source.readText(Charsets.UTF_8)
                    dest.parentFile?.mkdirs()
                    dest.writeText(content, Charsets.UTF_8)
                    source.delete()
                    content
                } else {
                    dest.readText(Charsets.UTF_8)
                }
                updateSkillsInit()
                WorkspaceFile(
                    name = dest.name,
                    relativePath = "habilidades/${dest.name}",
                    content = code,
                    sizeBytes = dest.length(),
                    lastModifiedMs = dest.lastModified(),
                )
            }
        }

    suspend fun discardWorkshopTool(fileName: String) = withContext(Dispatchers.IO) {
        val cleanName = fileName.trim().replace("/", "_")
        val source = File(workspaceRoot, "taller/$cleanName")
        if (source.exists() && cleanName != "creador.py" && cleanName != "probador.py") {
            source.delete()
        }
    }

    private fun updateSkillsInit() {
        val skillNames = File(workspaceRoot, "habilidades")
            .listFiles()
            ?.filter { it.isFile && it.name.endsWith(".py") && it.name != "__init__.py" }
            ?.sortedBy { it.name }
            ?.map { "\"${it.name}\"" }
            .orEmpty()
        val initContent = buildString {
            appendLine("\"\"\"")
            appendLine("habilidades/__init__.py")
            appendLine("Habilidades aprendidas por el agente tras pruebas en taller/.")
            appendLine("\"\"\"")
            appendLine()
            appendLine("HABILIDADES_APRENDIDAS = [${skillNames.joinToString(", ")}]")
            appendLine()
            appendLine("def registrar(nombre: str):")
            appendLine("    if nombre not in HABILIDADES_APRENDIDAS:")
            appendLine("        HABILIDADES_APRENDIDAS.append(nombre)")
        }
        File(workspaceRoot, "habilidades/__init__.py").writeText(initContent, Charsets.UTF_8)
    }

    suspend fun listAvailableToolsAndSkills(): List<String> = withContext(Dispatchers.IO) {
        ensureSeeded()
        val tools = listFilesSync("herramientas").map { "herramientas/${it.name}" }
        val skills = listFilesSync("habilidades")
            .filter { it.name != "__init__.py" }
            .map { "habilidades/${it.name}" }
        tools + skills
    }

    suspend fun readHistorialEntries(): List<Triple<String, String, Long>> = withContext(Dispatchers.IO) {
        val file = File(workspaceRoot, "datos/historial.json")
        if (!file.exists()) return@withContext emptyList()
        val array = runCatching { JSONArray(file.readText(Charsets.UTF_8)) }.getOrElse { return@withContext emptyList() }
        val result = mutableListOf<Triple<String, String, Long>>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val role = obj.optString("rol", "user")
            val text = obj.optString("texto", "")
            val ts = obj.optLong("timestampMs", System.currentTimeMillis())
            if (text.isNotBlank()) result.add(Triple(role, text, ts))
        }
        result
    }

    suspend fun syncHistorialFromMessages(messages: List<MessageEntity>) = withContext(Dispatchers.IO) {
        val file = File(workspaceRoot, "datos/historial.json")
        file.parentFile?.mkdirs()
        val arr = JSONArray()
        messages.takeLast(120).forEach { m ->
            val role = if (m.sender == MessageSender.USER.name) "user" else "model"
            arr.put(
                JSONObject()
                    .put("rol", role)
                    .put("texto", m.text.take(2000))
                    .put("timestampMs", m.timestampMs)
            )
        }
        file.writeText(arr.toString(2), Charsets.UTF_8)
    }

    suspend fun appendHistorialJson(role: String, text: String) = withContext(Dispatchers.IO) {
        val file = File(workspaceRoot, "datos/historial.json")
        file.parentFile?.mkdirs()
        val array = runCatching {
            if (file.exists()) JSONArray(file.readText(Charsets.UTF_8)) else JSONArray()
        }.getOrElse { JSONArray() }
        array.put(
            JSONObject()
                .put("rol", role)
                .put("texto", text.take(2000))
                .put("timestampMs", System.currentTimeMillis())
        )
        // Keep last 120 entries so full recent conversation is persisted cleanly
        val trimmed = JSONArray()
        val start = (array.length() - 120).coerceAtLeast(0)
        for (i in start until array.length()) {
            trimmed.put(array.get(i))
        }
        file.writeText(trimmed.toString(2), Charsets.UTF_8)
    }

    suspend fun clearHistorialJson() = withContext(Dispatchers.IO) {
        val file = File(workspaceRoot, "datos/historial.json")
        file.parentFile?.mkdirs()
        file.writeText("[]", Charsets.UTF_8)
    }

    private fun sanitizeRelativePath(path: String): String {
        val normalized = path.trim().replace("\\", "/").trimStart('/')
        require(!normalized.contains("..")) { "Ruta no permitida" }
        return normalized
    }

    fun readHfToken(): String {
        val prefs = context.getSharedPreferences("agente_secure_prefs", Context.MODE_PRIVATE)
        return prefs.getString("hf_token", "").orEmpty()
    }

    fun saveHfToken(token: String) {
        val prefs = context.getSharedPreferences("agente_secure_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("hf_token", token.trim()).apply()
    }
}
