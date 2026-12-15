package com.github.aiedu

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.aiedu.data.engine.SmallLlmPromptBuilder
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeInferenceIsolationTest {
    @Test
    fun nativeInferenceCanRunSequentiallyWithLongInputAndAfterReinitialization() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val modelFile = File(context.filesDir, "offline-models/qwen35-08b-mixed48.litertlm")
        check(modelFile.isFile) { "Isolated inference test model is missing: ${modelFile.name}" }
        assertEquals(EXPECTED_MODEL_SHA256, sha256(modelFile))
        val shortPrompt = "Explain why a falling object accelerates."
        val longPrompt = buildString {
            repeat(18) {
                append("Explain conservation of energy using a simple physics example. ")
            }
        }
        var engine: Engine? = null
        var primaryFailure: Throwable? = null
        try {
            val firstEngine = newEngine(context, modelFile)
            engine = firstEngine
            firstEngine.initialize()
            assertTrue(firstEngine.isInitialized())

            assertInference(firstEngine, shortPrompt, "first")
            assertInference(firstEngine, shortPrompt, "second")
            repeat(10) { index ->
                assertInference(firstEngine, shortPrompt, "sequential-${index + 1}")
            }
            assertInference(firstEngine, longPrompt, "long")

            firstEngine.close()
            assertFalse(firstEngine.isInitialized())
            val reinitializedEngine = newEngine(context, modelFile)
            engine = reinitializedEngine
            reinitializedEngine.initialize()
            assertInference(reinitializedEngine, shortPrompt, "after-reinitialization")
        } catch (error: Throwable) {
            primaryFailure = error
            logFailure(context, modelFile, error)
            throw error
        } finally {
            val activeEngine = engine
            if (activeEngine?.isInitialized() == true) {
                try {
                    activeEngine.close()
                } catch (cleanupError: Throwable) {
                    val original = primaryFailure
                    if (original != null) {
                        original.addSuppressed(cleanupError)
                    } else {
                        throw cleanupError
                    }
                }
            }
        }
    }

    private fun assertInference(engine: Engine, prompt: String, stage: String) {
        val startedAt = SystemClock.elapsedRealtime()
        Log.i(
            TAG,
            "stage=$stage thread=${Thread.currentThread().name} " +
                "thread_state=${Thread.currentThread().state} prompt_chars=${prompt.length} " +
                "max_num_tokens=$MAX_CONTEXT_TOKENS max_output_tokens=$MAX_OUTPUT_TOKENS " +
                "thinking=false backend=CPU top_k=$TOP_K top_p=$TOP_P temperature=$TEMPERATURE"
        )
        val response = engine.createConversation(conversationConfig()).use { conversation ->
            conversation.sendMessage(prompt).toString().trim()
        }
        Log.i(
            TAG,
            "stage=$stage completed duration_ms=${SystemClock.elapsedRealtime() - startedAt} " +
                "response_chars=${response.length}"
        )
        assertTrue("$stage returned an empty response", response.isNotBlank())
    }

    private fun newEngine(context: Context, modelFile: File) = Engine(
        EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = Backend.CPU(),
            maxNumTokens = MAX_CONTEXT_TOKENS,
            cacheDir = context.cacheDir.absolutePath
        )
    )

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun conversationConfig() = ConversationConfig(
        systemInstruction = com.google.ai.edge.litertlm.Contents.of(
            SmallLlmPromptBuilder.SYSTEM_INSTRUCTION
        ),
        samplerConfig = SamplerConfig(topK = TOP_K, topP = TOP_P, temperature = TEMPERATURE),
        maxOutputToken = MAX_OUTPUT_TOKENS,
        thinkingConfig = ThinkingConfig(enableThinking = false)
    )

    private fun logFailure(context: Context, model: File, error: Throwable) {
        val memory = ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        Log.e(
            TAG,
            "Native inference failure; thread=${Thread.currentThread().name}, " +
                "model=${model.name}, model_bytes=${model.length()}, " +
                "available_ram_bytes=${memory.availMem}, total_ram_bytes=${memory.totalMem}, " +
                "low_memory=${memory.lowMemory}; error follows",
            error
        )
    }

    private companion object {
        const val TAG = "NativeInferenceIsolation"
        const val EXPECTED_MODEL_SHA256 = "61c65dbcaa86461184df1b60a82941c5d3e65fb535411d1b2192ccf222e98b35"
        const val MAX_CONTEXT_TOKENS = 1536
        const val MAX_OUTPUT_TOKENS = 64
        const val TOP_K = 30
        const val TOP_P = 0.9
        const val TEMPERATURE = 0.5
    }
}
