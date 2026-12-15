package com.github.aiedu.data.engine

/**
 * Context-aware physics symbol, terminology, and unit disambiguator for Grade 12 Physics.
 * Distinguishes symbols such as `K` (Kelvin), `k` (Boltzmann/spring/wave constant),
 * and `kcal` (kilocalorie) from surrounding context without global blind replacement.
 */
object PhysicsTermResolver {

    enum class SymbolMeaning {
        KELVIN_TEMPERATURE,
        KILOCALORIE_ENERGY,
        BOLTZMANN_CONSTANT,
        KINETIC_ENERGY_OR_OTHER
    }

    data class TermResolution(
        val resolvedSymbols: Set<SymbolMeaning>,
        val isTemperatureKelvinContext: Boolean,
        val isKilocalorieContext: Boolean,
        val normalizedQueryForRetrieval: String,
        val promptGuidance: String?
    )

    private val DEGREE_K_REGEX = Regex("""(?i)\bđộ\s*k\b|\bdo\s*k\b|°\s*k\b""")
    private val KELVIN_WORD_REGEX = Regex("""(?i)\bkelvin\b""")
    private val NUMERIC_KELVIN_REGEX = Regex("""\b\d+(?:[.,]\d+)?\s*K\b""")
    private val TEMP_FUNC_K_REGEX = Regex("""\bT\s*\(\s*K\s*\)|\(\s*K\s*\)\s*=|J/\(?(?:kg|mol)[·*]K\)?|J/K\b""")
    private val KCAL_REGEX = Regex("""(?i)\b(?:k\s*cal|kilocalorie|kilocalories|kilôcalo|kilocalo|calo)\b""")
    private val BOLTZMANN_REGEX = Regex("""\bk_?B\b|\b1[.,]38\s*[×x*·]?\s*10\^?[-−]23""")
    private val TEMPERATURE_CONTEXT_CUES = listOf(
        "nhiet do", "nhiệt độ", "thang nhiet", "thang nhiệt", "tuyet doi", "tuyệt đối",
        "celsius", "°c", "do c", "độ c", "do k", "độ k", "kelvin",
        "nhiet dong", "nhiệt động", "khi li tuong", "khi ly tuong", "khí lí tưởng", "khí lý tưởng",
        "dang nhiet", "dang ap", "dang tich", "đẳng nhiệt", "đẳng áp", "đẳng tích",
        "nhiet dung rieng", "nhiệt dung riêng", "do bien thien", "độ biến thiên", "chenh lech", "chênh lệch"
    )
    private val ENERGY_FOOD_HEAT_CUES = listOf(
        "calo", "kilocalo", "kilocalorie", "kcal", "dinh duong", "dinh dưỡng", "thuc an", "thức ăn"
    )
    private val KELVIN_STANDALONE_CUES = listOf(
        "dung k", "dùng k", "don vi k", "đơn vị k", "ki hieu k", "kí hiệu k", "ky hieu k", "ký hiệu k"
    )

    fun resolve(text: String): TermResolution {
        if (text.isBlank()) {
            return TermResolution(
                resolvedSymbols = emptySet(),
                isTemperatureKelvinContext = false,
                isKilocalorieContext = false,
                normalizedQueryForRetrieval = "",
                promptGuidance = null
            )
        }

        val lower = text.lowercase()
        val normalized = SocraticReplyFormatter.normalizeForIntent(text)
        val hasKcal = KCAL_REGEX.containsMatchIn(text) || ENERGY_FOOD_HEAT_CUES.any(normalized::contains)
        val hasBoltzmann = BOLTZMANN_REGEX.containsMatchIn(text) ||
            ("boltzmann" in normalized && ("k" in normalized.split(' ') || "k_b" in lower))
        val hasTempCues = TEMPERATURE_CONTEXT_CUES.any { it in lower || it in normalized }
        val hasExplicitDegreeK = DEGREE_K_REGEX.containsMatchIn(text) || DEGREE_K_REGEX.containsMatchIn(normalized)
        val hasKelvinWord = KELVIN_WORD_REGEX.containsMatchIn(text)
        val hasNumericK = NUMERIC_KELVIN_REGEX.containsMatchIn(text)
        val hasTempFuncOrCompoundUnit = TEMP_FUNC_K_REGEX.containsMatchIn(text)
        val hasStandaloneKelvinCue = KELVIN_STANDALONE_CUES.any(normalized::contains) && hasTempCues

        val isKelvin = !hasKcal && (
            hasExplicitDegreeK ||
                hasKelvinWord ||
                hasTempFuncOrCompoundUnit ||
                hasStandaloneKelvinCue ||
                (hasNumericK && (hasTempCues || !hasBoltzmann))
            )

        val symbols = buildSet {
            if (isKelvin) add(SymbolMeaning.KELVIN_TEMPERATURE)
            if (hasKcal) add(SymbolMeaning.KILOCALORIE_ENERGY)
            if (hasBoltzmann) add(SymbolMeaning.BOLTZMANN_CONSTANT)
        }

        val expandedQuery = if (isKelvin) {
            "$text kelvin nhiệt độ tuyệt đối đơn vị SI độ C chuyển đổi 273,15 độ biến thiên"
        } else {
            text
        }

        val guidance = if (isKelvin) {
            "Giải thích đơn vị nhiệt độ tuyệt đối Kelvin (kí hiệu K): " +
                "K là đơn vị đo nhiệt độ nhiệt động lực học trong hệ SI (không phải kcal/kilocalorie và khác hằng số Boltzmann k_B). " +
                "Theo quy ước SGK, viết là K, không viết °K. " +
                "Phân biệt giá trị nhiệt độ T(K) = t(°C) + 273,15 với độ biến thiên/độ chênh nhiệt độ ΔT(K) = Δt(°C) (không cộng 273,15 cho độ chênh)."
        } else {
            null
        }

        return TermResolution(
            resolvedSymbols = symbols,
            isTemperatureKelvinContext = isKelvin,
            isKilocalorieContext = hasKcal,
            normalizedQueryForRetrieval = expandedQuery,
            promptGuidance = guidance
        )
    }

    /**
     * Checks if a candidate reply confuses Kelvin (K) with kilocalorie (kcal).
     */
    fun hasKelvinSemanticConfusion(question: String, reply: String): Boolean {
        val qResolution = resolve(question)
        if (!qResolution.isTemperatureKelvinContext) return false
        val normalizedReply = SocraticReplyFormatter.normalizeForIntent(reply)
        return KCAL_REGEX.containsMatchIn(reply) &&
            !("khong phai kcal" in normalizedReply || "khac kcal" in normalizedReply || "khac voi kcal" in normalizedReply)
    }
}
