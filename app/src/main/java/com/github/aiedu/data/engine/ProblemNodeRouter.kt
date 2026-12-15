package com.github.aiedu.data.engine

/** Lightweight local routing over the bundled Grade 12 graph. */
class ProblemNodeRouter(private val graph: KgDocument) {
    fun match(text: String, currentNodeId: String): String =
        matchOrNull(text, currentNodeId) ?: currentNodeId

    fun matchOrNull(text: String, currentNodeId: String = ""): String? {
        val query = normalize(text)
        if (query.isBlank()) return null
        if (OUT_OF_GRAPH_MARKERS.any(query::contains)) {
            return null
        }
        if (RADIOACTIVE_DECAY_MARKERS.any(query::contains)) {
            return graph.nodes.firstOrNull { it.id == "NUC12_N4" }?.id
                ?: graph.nodes.firstOrNull { it.id.startsWith("NUC12_") }?.id
        }
        magneticTarget(query)?.let { target ->
            return graph.nodes.firstOrNull { it.id == target }?.id
        }
        val termResolution = PhysicsTermResolver.resolve(text)
        val gasQuantityTarget = gasQuantityTarget(text)
        val hasGasContext = GAS_CONTEXT_MARKERS.any { query.contains(it) } ||
            termResolution.isTemperatureKelvinContext ||
                gasQuantityTarget != null
        val hasMagnetismContext = MAGNETISM_CONTEXT_MARKERS.any { query.contains(it) }

        val ranked = graph.nodes.map { node ->
            if (
                hasGasContext &&
                !hasMagnetismContext &&
                node.id.startsWith("MAG12_")
            ) {
                return@map node.id to 0.0
            }
            val aliases = aliases[node.id].orEmpty()
            node.id to score(node, aliases, query)
        }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        if (
            best.second < MIN_MATCH_SCORE &&
            hasGasContext &&
            !hasMagnetismContext &&
            gasQuantityTarget != null
        ) {
            return gasQuantityTarget
        }
        if (
            best.second < MIN_MATCH_SCORE &&
            termResolution.isTemperatureKelvinContext &&
            !hasMagnetismContext
        ) {
            return graph.nodes.firstOrNull { it.id == "GAS12_N1" }?.id
        }
        val currentScore = if (currentNodeId.isNotBlank()) {
            ranked.firstOrNull { it.first == currentNodeId }?.second ?: 0.0
        } else {
            0.0
        }
        return if (
            best.second >= MIN_MATCH_SCORE &&
            best.first != currentNodeId &&
            best.second > currentScore * ROUTE_MARGIN
        ) best.first else null
    }

    private fun gasQuantityTarget(text: String): String? {
        val temperature = Regex("""\d+(?:[.,]\d+)?\s*K\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
        val pressure = Regex("""\d+(?:[.,]\d+)?\s*kPa\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
        val volume = Regex("""\d+(?:[.,]\d+)?\s*m(?:\^?3|³)""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
        val density = Regex("""\d+(?:[.,]\d+)?\s*kg\s*/\s*m(?:\^?3|³)""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)

        return when {
            density -> "GAS12_N3"
            (temperature && pressure) || (pressure && volume) || (temperature && volume) -> "GAS12_N2"
            else -> null
        }
    }

    private fun magneticTarget(query: String): String? = when {
        "luc lorentz" in query -> "MAG12_N3"
        listOf("dinh luat faraday", "dinh luat lenz", "suat dien dong cam ung", "faraday", "lenz")
            .any(query::contains) -> "MAG12_N5"

        listOf("tu thong", "cam ung dien tu").any(query::contains) -> "MAG12_N4"
        listOf("luc tu", "luc ampe").any(query::contains) -> "MAG12_N2"
        listOf("tu truong", "cam ung tu").any(query::contains) -> "MAG12_N1"
        else -> null
    }

    private fun score(node: KgNode, nodeAliases: List<String>, query: String): Double {
        if (query.isBlank()) return 0.0
        val queryTokens = query.split(' ').filter { it.length > 2 }.toSet()
        val fields = listOf(node.title, node.chapter) +
                node.coreConceptsAndConditions +
                node.misconceptions.flatMap { listOf(it.symptom) + it.keywords }
        val nodeTokens = fields.flatMap { normalize(it).split(' ') }
            .filter { it.length > 2 && it !in COMMON_WORDS }
            .toSet()

        val tokenScore = queryTokens.intersect(nodeTokens).sumOf { token ->
            0.8 + (token.length.coerceAtMost(10) * 0.08)
        }
        val aliasScore = nodeAliases.sumOf { rawAlias ->
            val alias = normalize(rawAlias)
            if (alias.isBlank()) 0.0
            else if (' ' in alias && query.contains(alias)) 5.0 + alias.split(' ').size
            else if (' ' !in alias && alias in queryTokens) 2.5
            else 0.0
        }
        return tokenScore + aliasScore
    }

    private fun normalize(value: String) =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")

    companion object {
        private const val MIN_MATCH_SCORE = 2.5
        private const val ROUTE_MARGIN = 1.15

        private val COMMON_WORDS = setOf(
            "của", "trong", "cho", "với", "một", "các", "được", "này", "theo",
            "đại", "lượng", "điều", "kiện", "bài", "toán", "tính", "xác", "định",
            "nêu", "hãy", "em", "và", "hay", "hoặc", "khi", "nếu", "thì"
        )

        private val GAS_CONTEXT_MARKERS = listOf(
            "khí", "nhiệt độ", "áp suất", "thể tích", "khối lượng riêng", "mật độ",
            "khinh khí cầu", "lực đẩy", "khí nóng", "kelvin", "kpa", "kg m", "m3"
        )

        private val MAGNETISM_CONTEXT_MARKERS = listOf(
            "từ thông", "cảm ứng điện từ", "cảm ứng từ", "lực từ", "lực lorentz",
            "định luật lenz", "định luật faraday", "suất điện động cảm ứng", "từ trường"
        )

        private val OUT_OF_GRAPH_MARKERS = listOf(
            "quang điện", "hiệu ứng quang điện", "hiện tượng quang điện",
            "giới hạn quang điện", "công thoát", "photon",
            "quang dien", "hieu ung quang dien", "hien tuong quang dien"
        )

        private val aliases = mapOf(
            "TH12_N1" to listOf(
                "nội năng", "nguyên lí 1", "nguyên lý 1", "nhiệt động lực học",
                "định luật nhiệt động lực học", "delta u", "định luật 1 nhiệt động lực học"
            ),
            "TH12_N2" to listOf("nhiệt dung riêng", "chuyển thể", "nóng chảy", "nhiệt hóa hơi"),
            "TH12_N3" to listOf(
                "nhiệt nóng chảy riêng",
                "nhiệt hóa hơi riêng",
                "lambda m",
                "nhiều giai đoạn chuyển thể"
            ),
            "GAS12_N1" to listOf(
                "đẳng quá trình", "đẳng nhiệt", "đẳng áp", "đẳng tích",
                "định luật boyle", "định luật charles", "thuyết động học phân tử"
            ),
            "GAS12_N2" to listOf(
                "khí lí tưởng", "khí lý tưởng", "phương trình trạng thái",
                "phương trình khí", "state equation", "ideal gas", "pv=nrt",
                "số mol", "hằng số khí"
            ),
            "GAS12_N3" to listOf(
                "khối lượng riêng", "mật độ khí", "mật độ phân tử", "density",
                "khinh khí cầu", "lực đẩy", "bay lên", "nhiệt độ tăng mật độ",
                "áp suất động học phân tử"
            ),
            "MAG12_N1" to listOf("từ trường", "đường sức từ", "cảm ứng từ", "vectơ b", "tesla"),
            "MAG12_N2" to listOf("lực từ", "dây dẫn mang dòng", "lực ampe", "b il sin"),
            "MAG12_N3" to listOf("lực lorentz", "điện tích chuyển động", "electron trong từ trường"),
            "MAG12_N4" to listOf("từ thông", "cảm ứng điện từ", "phi=bs", "khung dây"),
            "MAG12_N5" to listOf("định luật lenz", "định luật faraday", "suất điện động cảm ứng"),
            "MAG12_N6" to listOf("dòng điện xoay chiều", "máy phát điện", "truyền tải điện", "công suất hao phí"),
            "NUC12_N1" to listOf("cấu trúc hạt nhân", "độ hụt khối", "số khối", "proton neutron"),
            "NUC12_N2" to listOf("năng lượng liên kết", "năng lượng liên kết riêng", "mev/nucleon", "độ bền hạt nhân"),
            "NUC12_N3" to listOf("phản ứng hạt nhân", "bảo toàn số khối", "bảo toàn điện tích", "năng lượng phản ứng"),
            "NUC12_N4" to listOf(
                "phóng xạ", "phân rã phóng xạ", "số hạt còn lại", "số hạt nhân còn lại",
                "hằng số phân rã", "chu kì bán rã", "chu kỳ bán rã", "hạt nhân phân rã"
            ),
            "NUC12_N5" to listOf("phân hạch", "nhiệt hạch", "phản ứng dây chuyền")
        )

        private val RADIOACTIVE_DECAY_MARKERS = listOf(
            "phóng xạ", "số hạt phóng xạ còn lại", "số hạt nhân phóng xạ còn lại",
            "số hạt còn lại do phóng xạ", "số hạt còn lại", "số hạt nhân còn lại",
            "hằng số phân rã", "chu kì bán rã", "chu kỳ bán rã", "phân rã phóng xạ"
        )
    }
}
