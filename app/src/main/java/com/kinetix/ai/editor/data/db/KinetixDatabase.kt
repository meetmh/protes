package com.kinetix.ai.editor.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.kinetix.ai.editor.data.model.ClipProjectEntity
import com.kinetix.ai.editor.data.model.StyleTemplate
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

@Dao
interface TemplateDao {
    @Query("SELECT * FROM style_templates ORDER BY isBuiltIn DESC, createdAtEpochMs DESC")
    fun observeAll(): Flow<List<StyleTemplate>>

    @Query("SELECT * FROM style_templates ORDER BY isBuiltIn DESC, createdAtEpochMs DESC")
    suspend fun getAll(): List<StyleTemplate>

    @Query("SELECT * FROM style_templates WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): StyleTemplate?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(template: StyleTemplate)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(templates: List<StyleTemplate>)

    @Delete
    suspend fun delete(template: StyleTemplate)
}

@Dao
interface ClipProjectDao {
    @Query("SELECT * FROM clip_projects ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<ClipProjectEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(projects: List<ClipProjectEntity>)

    @Query("UPDATE clip_projects SET exportStatus = :status, exportedFilePath = :path WHERE id = :id")
    suspend fun updateExportStatus(id: String, status: String, path: String?)

    @Query("DELETE FROM clip_projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [StyleTemplate::class, ClipProjectEntity::class],
    version = 1,
    exportSchema = false
)
abstract class KinetixDatabase : RoomDatabase() {
    abstract fun templateDao(): TemplateDao
    abstract fun clipProjectDao(): ClipProjectDao

    companion object {
        @Volatile
        private var INSTANCE: KinetixDatabase? = null

        fun getInstance(context: Context): KinetixDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    KinetixDatabase::class.java,
                    "kinetix_ai_studio.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }

        suspend fun seedStarterTemplatesIfNeeded(context: Context, db: KinetixDatabase) {
            val json = Json { ignoreUnknownKeys = true }
            val raw = context.assets.open("starter_templates.json").bufferedReader().use { it.readText() }
            val starters = json.decodeFromString<List<StyleTemplate>>(raw)
            db.templateDao().insertAllIgnore(starters)
        }
    }
}
