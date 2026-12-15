package com.github.aiedu.data.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume

object OnDeviceProblemImageTextExtractor {
    private const val TAG = "ProblemImageText"

    suspend fun extract(context: Context, uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                val image = InputImage.fromFilePath(context, Uri.parse(uriString))
                suspendCancellableCoroutine { continuation ->
                    recognizer.process(image)
                        .addOnSuccessListener { result ->
                            if (continuation.isActive) continuation.resume(result.text.trim().ifBlank { null })
                        }
                        .addOnFailureListener { error ->
                            Log.w(TAG, "Unable to recognize text in attached problem image", error)
                            if (continuation.isActive) continuation.resume(null)
                        }
                }
            } catch (error: IOException) {
                Log.w(TAG, "Unable to open attached problem image for local text recognition", error)
                null
            } catch (error: SecurityException) {
                Log.w(TAG, "No permission to read attached problem image for local text recognition", error)
                null
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "Attached problem image URI is invalid", error)
                null
            } finally {
                recognizer.close()
            }
        }
    }
}
