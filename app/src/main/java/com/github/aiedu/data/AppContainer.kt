package com.github.aiedu.data

import android.content.Context
import androidx.room.Room
import com.github.aiedu.data.engine.KgDocument
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.RagCorpus
import com.github.aiedu.data.local.AIEduDatabase
import com.github.aiedu.data.local.MIGRATION_1_2
import com.github.aiedu.data.local.MIGRATION_2_3
import com.github.aiedu.data.local.MIGRATION_3_4
import com.github.aiedu.data.local.MIGRATION_4_5
import com.github.aiedu.data.local.MIGRATION_5_6
import com.github.aiedu.data.local.MIGRATION_6_7
import com.github.aiedu.data.local.PreferencesStore
import com.github.aiedu.data.local.SecureSettings
import com.github.aiedu.data.remote.ByokLlmClient

object AppContainer {
    @Volatile
    private var dbInstance: AIEduDatabase? = null

    @Volatile
    private var assetsInstance: Pair<KgDocument, RagCorpus>? = null

    fun database(context: Context): AIEduDatabase {
        return dbInstance ?: synchronized(this) {
            dbInstance ?: Room.databaseBuilder(
                context.applicationContext,
                AIEduDatabase::class.java,
                "aiedu.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
                .also { dbInstance = it }
        }
    }

    fun knowledgeAssets(context: Context): Pair<KgDocument, RagCorpus> {
        return assetsInstance ?: synchronized(this) {
            assetsInstance ?: KnowledgeAssetLoader.loadFromAssets(context.applicationContext)
                .also { (kg, rag) ->
                    PhysicsCurriculum.hydrateFromAssets(kg, rag)
                    assetsInstance = kg to rag
                }
        }
    }

    fun settings(context: Context) = SecureSettings(context.applicationContext)

    fun preferences(context: Context) = PreferencesStore(context.applicationContext)

    fun byokClient() = ByokLlmClient()
}
