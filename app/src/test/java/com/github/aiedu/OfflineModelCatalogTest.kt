package com.github.aiedu

import com.github.aiedu.data.offline.DeviceMemory
import com.github.aiedu.data.offline.ModelCatalogFilter
import com.github.aiedu.data.offline.ModelDownloadProgress
import com.github.aiedu.data.offline.ModelDownloadFileStore
import com.github.aiedu.data.offline.OfflineModel
import com.github.aiedu.data.offline.OfflineModelCatalog
import com.github.aiedu.data.offline.OfflineModelCatalogParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OfflineModelCatalogTest {
    @Test
    fun bundledCatalogContainsUsableCompactModels() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .first { it.exists() }
        val models = OfflineModelCatalogParser.parse(
            File(assetsDir, "offline_model_catalog.json").readText()
        )

        assertEquals(7, models.size)
        assertTrue(
            models.any {
                it.id == "qwen3-06b-int4" &&
                    it.sizeBytes < 400_000_000L &&
                    it.paramBillions == 0.6 &&
                    !it.requiresLoginOrToken
            }
        )
        assertTrue(models.filter { it.id.startsWith("gemma") }.all { it.requiresLoginOrToken })
    }

    @Test
    fun expandedBundledCatalogKeepsSizeLoginAndMemoryFiltersAccurate() {
        val models = bundledCatalog()
        val ultraLight = models.first { it.id == "qwen35-08b-mixed48" }
        val balanced = models.first { it.id == "qwen35-2b-int8" }
        val threeB = models.first { it.id == "smollm3-3b-q4" }
        val fourB = models.first { it.id == "qwen35-4b-int8" }
        val memory = DeviceMemory(4096, 8192, lowMemory = false)

        assertTrue(models.any { it.paramBillions?.let { size -> size in 1.5..4.0 } == true })
        assertTrue(
            models.filter { (it.paramBillions ?: 0.0) >= 1.5 }
                .all {
                    it.stemSubjects.orEmpty().containsAll(listOf("Vật lí", "Toán", "Hóa học")) &&
                        !it.stemRecommendation.isNullOrBlank()
                }
        )
        assertEquals(0.8, ultraLight.paramBillions!!, 0.0)
        assertEquals(1500, ultraLight.minAvailableRamMb)
        assertEquals(2.0, balanced.paramBillions!!, 0.0)
        assertEquals(6144, balanced.minRamMb)
        assertEquals(3000, balanced.minAvailableRamMb)
        assertEquals(3.0, threeB.paramBillions!!, 0.0)
        assertEquals(4.0, fourB.paramBillions!!, 0.0)
        assertEquals(4_418_863_104L, fourB.sizeBytes)
        assertEquals(14_336, fourB.minRamMb)
        assertEquals(6_144, fourB.minAvailableRamMb)

        val atMost2B = OfflineModelCatalog.filter(
            models,
            query = "",
            filter = ModelCatalogFilter.ALL,
            memory = memory,
            installedModelId = null,
            atMost2B = true
        )
        assertTrue(atMost2B.none { it.id == threeB.id })
        assertTrue(atMost2B.all { it.paramBillions != null && it.paramBillions <= 2.0 })

        val noLogin = OfflineModelCatalog.filter(
            models,
            query = "",
            filter = ModelCatalogFilter.ALL,
            memory = memory,
            installedModelId = null,
            noLoginRequired = true
        )
        assertTrue(noLogin.isNotEmpty())
        assertTrue(noLogin.none { it.requiresLoginOrToken })

        assertTrue(OfflineModelCatalog.isSuitable(ultraLight, DeviceMemory(1500, 4096, false)))
        assertFalse(OfflineModelCatalog.isSuitable(ultraLight, DeviceMemory(1499, 4096, false)))
        assertFalse(OfflineModelCatalog.isSuitable(balanced, DeviceMemory(2500, 6144, false)))
        assertTrue(OfflineModelCatalog.isSuitable(balanced, DeviceMemory(3000, 6144, false)))
        assertFalse(OfflineModelCatalog.isSuitable(threeB, DeviceMemory(3072, 8192, true)))
        assertTrue(OfflineModelCatalog.isSuitable(threeB, DeviceMemory(3072, 8192, false)))

        val requirements = OfflineModelCatalog.memoryRequirements(threeB)
        assertEquals(8192, requirements.minTotalRamMb)
        assertEquals(3072, requirements.minAvailableRamMb)
        assertEquals(
            14_336,
            OfflineModelCatalog.memoryRequirements(model = null, modelSizeBytes = fourB.sizeBytes)
                .minTotalRamMb
        )
        assertFalse(
            OfflineModelCatalog.isSuitable(
                threeB,
                DeviceMemory(3071, 8192, lowMemory = false)
            )
        )
        assertTrue(
            OfflineModelCatalog.filter(
                models,
                query = "",
                filter = ModelCatalogFilter.SUITABLE,
                memory = DeviceMemory(3072, 8192, lowMemory = false),
                installedModelId = null
            ).any { it.id == threeB.id }
        )
        assertTrue(
            OfflineModelCatalog.isSuitable(
                fourB,
                DeviceMemory(6_144, 14_336, lowMemory = false)
            )
        )
        assertFalse(
            OfflineModelCatalog.isSuitable(
                fourB,
                DeviceMemory(6_143, 14_336, lowMemory = false)
            )
        )
        assertTrue(
            OfflineModelCatalog.filter(
                models,
                query = "",
                filter = ModelCatalogFilter.SUITABLE,
                memory = DeviceMemory(6_144, 14_336, lowMemory = false),
                installedModelId = null
            ).any { it.id == fourB.id }
        )
    }

    @Test
    fun parsesOptionalChecksumAndRejectsUnsafeDownloads() {
        val parsed = OfflineModelCatalogParser.parse(catalogJson())
        assertEquals(2, parsed.size)
        assertNull(parsed.first().sha256)
        assertEquals("a".repeat(64), parsed.last().sha256)
        assertEquals(0.6, parsed.first().paramBillions!!, 0.0)
        assertFalse(parsed.first().requiresLoginOrToken)

        val insecure = catalogJson().replace("https://", "http://")
        val error = runCatching { OfflineModelCatalogParser.parse(insecure) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)

        val missingLoginFlag = catalogJson().replace("\"requiresLoginOrToken\": false,", "")
        assertTrue(runCatching { OfflineModelCatalogParser.parse(missingLoginFlag) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun filtersBySearchAndDeviceSuitabilityUsingRuntimeMemoryFloor() {
        val models = OfflineModelCatalogParser.parse(catalogJson())
        val suitableMemory = DeviceMemory(1500, 4096, lowMemory = false)

        assertEquals(
            listOf("small"),
            OfflineModelCatalog.filter(
                models,
                query = "gọn",
                filter = ModelCatalogFilter.SUITABLE,
                memory = suitableMemory,
                installedModelId = null
            ).map { it.id }
        )
        assertTrue(
            OfflineModelCatalog.filter(
                models,
                query = "",
                filter = ModelCatalogFilter.SUITABLE,
                memory = DeviceMemory(1100, 8192, lowMemory = false),
                installedModelId = null
            ).isEmpty()
        )
        assertEquals(
            listOf("large"),
            OfflineModelCatalog.filter(
                models,
                query = "large",
                filter = ModelCatalogFilter.INSTALLED,
                memory = suitableMemory,
                installedModelId = "large"
            ).map { it.id }
        )
    }

    @Test
    fun combinesParameterSizeLoginAndSearchFilters() {
        val models = listOf(
            model("small", paramBillions = 0.6, requiresLoginOrToken = false),
            model("tiny-gated", paramBillions = 0.27, requiresLoginOrToken = true),
            model("two", paramBillions = 2.0, requiresLoginOrToken = false),
            model("large-open", paramBillions = 2.5, requiresLoginOrToken = false),
            model("unknown-open", paramBillions = null, requiresLoginOrToken = false)
        )
        val memory = DeviceMemory(4096, 4096, lowMemory = false)

        fun filtered(
            query: String = "",
            atMost2B: Boolean = false,
            noLoginRequired: Boolean = false
        ) = OfflineModelCatalog.filter(
            models = models,
            query = query,
            filter = ModelCatalogFilter.ALL,
            memory = memory,
            installedModelId = null,
            atMost2B = atMost2B,
            noLoginRequired = noLoginRequired
        ).map { it.id }

        assertEquals(listOf("small", "tiny-gated", "two"), filtered(atMost2B = true))
        assertEquals(listOf("small", "two", "large-open", "unknown-open"), filtered(noLoginRequired = true))
        assertEquals(listOf("small", "two"), filtered(atMost2B = true, noLoginRequired = true))
        assertTrue(filtered(query = "large", atMost2B = true, noLoginRequired = true).isEmpty())
    }

    @Test
    fun formatsParameterSizesAcrossCompactAndBillionScaleModels() {
        assertEquals("270M", OfflineModelCatalog.parameterSizeLabel(0.27))
        assertEquals("0.6B", OfflineModelCatalog.parameterSizeLabel(0.6))
        assertEquals("1B", OfflineModelCatalog.parameterSizeLabel(1.0))
        assertEquals("1.5B", OfflineModelCatalog.parameterSizeLabel(1.5))
        assertEquals("2B", OfflineModelCatalog.parameterSizeLabel(2.0))
    }

    @Test
    fun unsuitableDevicesCannotBeRecommendedDespiteHighAvailableMemory() {
        val model = OfflineModel("small", "Small", 100, 2048, "low", URL, notesVi = "Gọn")
        assertFalse(OfflineModelCatalog.isSuitable(model, DeviceMemory(1800, 2048, false)))
        assertFalse(OfflineModelCatalog.isSuitable(model, DeviceMemory(1800, 4096, true)))
        assertTrue(OfflineModelCatalog.isSuitable(model, DeviceMemory(1200, 3072, false)))
    }

    @Test
    fun downloadedFileCanBeRegisteredOnlyAfterAtomicPromotion() {
        val root = Files.createTempDirectory("model-store-test").toFile()
        try {
            val store = ModelDownloadFileStore(root)
            val model = OfflineModel("small", "Small", 100, 3072, "low", URL, notesVi = "Gọn")
            store.ensureDirectory()
            val partial = store.partialFile(model)
            partial.writeBytes(byteArrayOf(1, 2, 3))

            assertNull(store.registerablePath(partial))
            val destination = store.finalFile(model)
            store.promote(partial, destination)
            assertEquals(destination.absolutePath, store.registerablePath(destination))
            assertFalse(partial.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun downloadProgressIsBoundedToExpectedFileSize() {
        assertEquals(50, ModelDownloadProgress(50, 100).percent)
        assertEquals(100, ModelDownloadProgress(120, 100).percent)
        assertEquals(0, ModelDownloadProgress(10, 0).percent)
    }

    private fun catalogJson(): String = """
        [
          {
            "id": "small",
            "name": "Model gọn",
            "sizeBytes": 100,
            "minRamMb": 3072,
            "recommendedTier": "Máy RAM thấp",
            "downloadUrl": "$URL",
            "paramBillions": 0.6,
            "requiresLoginOrToken": false,
            "notesVi": "Gọn cho máy phổ thông"
          },
          {
            "id": "large",
            "name": "Model lớn",
            "sizeBytes": 200,
            "minRamMb": 4096,
            "recommendedTier": "Máy tầm trung",
            "downloadUrl": "$URL",
            "sha256": "${"a".repeat(64)}",
            "paramBillions": 2.5,
            "requiresLoginOrToken": true,
            "notesVi": "Cần RAM cao"
          }
        ]
    """.trimIndent()

    private fun bundledCatalog() = OfflineModelCatalogParser.parse(
        File(
            listOf(File("src/main/assets"), File("app/src/main/assets"))
                .first { it.exists() },
            "offline_model_catalog.json"
        ).readText()
    )

    private fun model(
        id: String,
        paramBillions: Double?,
        requiresLoginOrToken: Boolean
    ) = OfflineModel(
        id = id,
        name = id,
        sizeBytes = 100,
        minRamMb = 3072,
        recommendedTier = "Máy phổ thông",
        downloadUrl = URL,
        notesVi = id,
        paramBillions = paramBillions,
        requiresLoginOrToken = requiresLoginOrToken
    )

    private companion object {
        const val URL = "https://example.test/model.litertlm"
    }
}
