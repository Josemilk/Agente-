package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val text: String,
    val timestampMs: Long,
    val toolBadge: String? = null,
    val attachmentName: String? = null,
    val approvalToolName: String? = null,
    val approvalDescription: String? = null,
    val approvalOriginalPrompt: String? = null,
    val approvalKind: String? = null,
    val approvalStatus: String? = null,
    val approvalCode: String? = null,
    val approvalValidationNote: String? = null,
    val approvalModelUrl: String? = null,
    val imagePath: String? = null,
)

@Entity(tableName = "activity_logs")
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val stage: String,
    val message: String,
    val level: String,
    val timestampMs: Long,
)

@Entity(tableName = "personal_learning")
data class PersonalLearningEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val input: String,
    val expectedResponse: String,
    val createdAtMs: Long,
)


@Entity(tableName = "personal_memories")
data class PersonalMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val content: String,
    val source: String,
    val confidence: Float,
    val createdAtMs: Long,
    val lastAccessedAtMs: Long,
)

@Entity(tableName = "personal_skills")
data class PersonalSkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String,
    val instructions: String,
    val enabled: Boolean = true,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "brain_training_jobs")
data class BrainTrainingJobEntity(
    @PrimaryKey val id: String,
    val topic: String,
    val userRequest: String,
    val teacherModel: String,
    val baseModelId: String,
    val status: String,
    val examplesCount: Int,
    val remoteJobId: String?,
    val adapterPath: String?,
    val mergedModelPath: String?,
    val error: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "brain_training_examples")
data class BrainTrainingExampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: String,
    val instruction: String,
    val input: String,
    val output: String,
    val source: String,
    val approved: Boolean,
    val createdAtMs: Long,
)

@Entity(tableName = "personal_adapters")
data class PersonalAdapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val topic: String,
    val baseModelId: String,
    val adapterPath: String,
    val mergedModelPath: String?,
    val rank: Int,
    val status: String,
    val createdAtMs: Long,
)

@Entity(tableName = "memories")
data class MemoryNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val value: String,
    val updatedAtMs: Long,
)

@Dao
interface AgentDao {
    @Query("SELECT * FROM messages ORDER BY id ASC")
    fun observeMessages(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages ORDER BY id ASC")
    suspend fun getAllMessages(): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY id DESC LIMIT :limit")
    suspend fun getRecentMessages(limit: Int = 20): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(entity: MessageEntity): Long

    @Query("UPDATE messages SET text = :text, toolBadge = :toolBadge WHERE id = :id")
    suspend fun updateMessageText(id: Long, text: String, toolBadge: String?)

    @Query("UPDATE messages SET approvalStatus = :status WHERE id = :id")
    suspend fun updateApprovalStatus(id: Long, status: String)

    @Query("DELETE FROM messages")
    suspend fun clearMessages()

    @Query("SELECT * FROM activity_logs ORDER BY id DESC LIMIT 120")
    fun observeLogs(): Flow<List<ActivityLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(entity: ActivityLogEntity): Long

    @Query("DELETE FROM activity_logs")
    suspend fun clearLogs()

    @Query("SELECT * FROM memories ORDER BY updatedAtMs DESC LIMIT 40")
    suspend fun getRecentMemories(): List<MemoryNoteEntity>

    @Query("SELECT * FROM memories ORDER BY updatedAtMs DESC LIMIT 40")
    fun observeMemories(): Flow<List<MemoryNoteEntity>>

    @Query("DELETE FROM memories WHERE `key` = :key")
    suspend fun deleteMemoryByKey(key: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(entity: MemoryNoteEntity)

    @Query("DELETE FROM memories")
    suspend fun clearMemories()

    @Query("SELECT * FROM personal_learning ORDER BY createdAtMs DESC LIMIT 200")
    fun observePersonalLearning(): Flow<List<PersonalLearningEntity>>

    @Query("SELECT * FROM personal_learning ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getRecentPersonalLearning(limit: Int = 20): List<PersonalLearningEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPersonalLearning(entity: PersonalLearningEntity): Long

    @Query("SELECT * FROM personal_learning WHERE input = :input ORDER BY createdAtMs DESC LIMIT 1")
    suspend fun findPersonalLearningByInput(input: String): PersonalLearningEntity?

    @Query("UPDATE personal_learning SET category = :category, expectedResponse = :correctedResponse, createdAtMs = :updatedAtMs WHERE id = :id")
    suspend fun correctPersonalLearning(id: Long, category: String, correctedResponse: String, updatedAtMs: Long)

    @Query("DELETE FROM personal_learning WHERE id = :id")
    suspend fun deletePersonalLearning(id: Long)

    @Query("SELECT COUNT(*) FROM personal_learning")
    fun observePersonalLearningCount(): Flow<Int>

    @Query("SELECT * FROM personal_memories ORDER BY lastAccessedAtMs DESC LIMIT :limit")
    suspend fun getRecentPersonalMemories(limit: Int = 200): List<PersonalMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPersonalMemory(entity: PersonalMemoryEntity): Long

    @Query("UPDATE personal_memories SET confidence = 0.1 WHERE source = 'conversation' AND content LIKE '%' || :queryFragment || '%'")
    suspend fun deprioritizeCorrectedConversationMemory(queryFragment: String)

    @Query("SELECT * FROM personal_memories ORDER BY createdAtMs DESC LIMIT 200")
    fun observePersonalMemories(): Flow<List<PersonalMemoryEntity>>

    @Query("SELECT * FROM personal_skills WHERE enabled = 1 ORDER BY updatedAtMs DESC")
    suspend fun getEnabledPersonalSkills(): List<PersonalSkillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPersonalSkill(entity: PersonalSkillEntity): Long

    @Query("SELECT * FROM brain_training_jobs ORDER BY createdAtMs DESC LIMIT 30")
    fun observeBrainTrainingJobs(): Flow<List<BrainTrainingJobEntity>>

    @Query("SELECT * FROM brain_training_jobs WHERE id = :id LIMIT 1")
    suspend fun getBrainTrainingJob(id: String): BrainTrainingJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBrainTrainingJob(entity: BrainTrainingJobEntity)

    @Query("UPDATE brain_training_jobs SET status = :status, examplesCount = :examplesCount, remoteJobId = :remoteJobId, adapterPath = :adapterPath, mergedModelPath = :mergedModelPath, error = :error, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateBrainTrainingJob(id: String, status: String, examplesCount: Int, remoteJobId: String?, adapterPath: String?, mergedModelPath: String?, error: String?, updatedAtMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBrainTrainingExamples(examples: List<BrainTrainingExampleEntity>)

    @Query("SELECT * FROM brain_training_examples WHERE jobId = :jobId ORDER BY id ASC")
    suspend fun getTrainingExamples(jobId: String): List<BrainTrainingExampleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPersonalAdapter(entity: PersonalAdapterEntity): Long

    @Query("SELECT * FROM personal_adapters ORDER BY createdAtMs DESC")
    fun observePersonalAdapters(): Flow<List<PersonalAdapterEntity>>
}

@Database(
    entities = [MessageEntity::class, ActivityLogEntity::class, MemoryNoteEntity::class, PersonalLearningEntity::class, PersonalMemoryEntity::class, PersonalSkillEntity::class, BrainTrainingJobEntity::class, BrainTrainingExampleEntity::class, PersonalAdapterEntity::class],
    version = 5,
    exportSchema = false,
)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun agentDao(): AgentDao

    companion object {
        @Volatile
        private var INSTANCE: AgentDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                runCatching {
                    db.execSQL("ALTER TABLE messages ADD COLUMN approvalModelUrl TEXT")
                }
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                runCatching {
                    db.execSQL("ALTER TABLE messages ADD COLUMN imagePath TEXT")
                }
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS personal_learning (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, category TEXT NOT NULL, input TEXT NOT NULL, expectedResponse TEXT NOT NULL, createdAtMs INTEGER NOT NULL)")
            }
        }


        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS personal_memories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, category TEXT NOT NULL, content TEXT NOT NULL, source TEXT NOT NULL, confidence REAL NOT NULL, createdAtMs INTEGER NOT NULL, lastAccessedAtMs INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS personal_skills (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL, instructions TEXT NOT NULL, enabled INTEGER NOT NULL, createdAtMs INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS brain_training_jobs (id TEXT NOT NULL PRIMARY KEY, topic TEXT NOT NULL, userRequest TEXT NOT NULL, teacherModel TEXT NOT NULL, baseModelId TEXT NOT NULL, status TEXT NOT NULL, examplesCount INTEGER NOT NULL, remoteJobId TEXT, adapterPath TEXT, mergedModelPath TEXT, error TEXT, createdAtMs INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS brain_training_examples (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, jobId TEXT NOT NULL, instruction TEXT NOT NULL, input TEXT NOT NULL, output TEXT NOT NULL, source TEXT NOT NULL, approved INTEGER NOT NULL, createdAtMs INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS personal_adapters (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, topic TEXT NOT NULL, baseModelId TEXT NOT NULL, adapterPath TEXT NOT NULL, mergedModelPath TEXT, rank INTEGER NOT NULL, status TEXT NOT NULL, createdAtMs INTEGER NOT NULL)")
            }
        }

        fun getInstance(context: Context): AgentDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AgentDatabase::class.java,
                    "memoria.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

fun MessageEntity.toModel(): ChatMessage {
    val toolName = approvalToolName
    val kindName = approvalKind
    val approvalData = if (toolName != null && kindName != null) {
        ToolApprovalData(
            toolName = toolName,
            description = approvalDescription.orEmpty(),
            originalPrompt = approvalOriginalPrompt.orEmpty(),
            kind = runCatching { ApprovalKind.valueOf(kindName) }.getOrDefault(ApprovalKind.CREATE_TOOL),
            status = runCatching { ApprovalStatus.valueOf(approvalStatus ?: "PENDING") }
                .getOrDefault(ApprovalStatus.PENDING),
            generatedCode = approvalCode,
            validationNote = approvalValidationNote,
            modelDownloadUrl = approvalModelUrl,
        )
    } else {
        null
    }
    return ChatMessage(
        id = id,
        sender = runCatching { MessageSender.valueOf(sender) }.getOrDefault(MessageSender.AGENT),
        text = text,
        timestampMs = timestampMs,
        toolBadge = toolBadge,
        attachmentName = attachmentName,
        approval = approvalData,
        imagePath = imagePath,
    )
}

fun ActivityLogEntity.toModel(): LiveActivityEvent = LiveActivityEvent(
    id = id,
    stage = runCatching { PipelineStage.valueOf(stage) }.getOrDefault(PipelineStage.IDLE),
    message = message,
    level = runCatching { LiveStatusLevel.valueOf(level) }.getOrDefault(LiveStatusLevel.IDLE),
    timestampMs = timestampMs,
)
