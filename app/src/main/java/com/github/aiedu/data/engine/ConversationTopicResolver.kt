package com.github.aiedu.data.engine

enum class TopicTransition {
    FOLLOW_UP,
    SAME_TOPIC_NEW_QUESTION,
    NEW_TOPIC,
    NEW_COMPARISON
}

data class ConversationTopicResolution(
    val activeTopicBefore: String?,
    val previousTopicId: String?,
    val currentTopicId: String?,
    val resolvedTopic: String,
    val transition: TopicTransition,
    val preserveResponseRequirements: Boolean,
    val isCoreferenceFollowUp: Boolean = false,
    val resolvedReferent: String? = null,
    val resolvedTopicIds: Set<String> = emptySet(),
    val broadTopic: String? = null,
    val isAmbiguousReferent: Boolean = false
) {
    val isFollowUp: Boolean
        get() = transition == TopicTransition.FOLLOW_UP

    val shouldPreserveTopicHistory: Boolean
        get() = transition == TopicTransition.FOLLOW_UP ||
                transition == TopicTransition.SAME_TOPIC_NEW_QUESTION
}

object ConversationTopicResolver {
    fun resolve(
        message: String,
        previousUserMessage: String?,
        activeTopicBefore: String?,
        intent: SocraticReplyFormatter.ConversationIntent
    ): ConversationTopicResolution {
        val previousTopic = activeTopicBefore?.takeIf(String::isNotBlank)
            ?: previousUserMessage?.takeIf(String::isNotBlank)
        val previousIds = topicIds(previousTopic.orEmpty())
        val currentIds = topicIds(message)
        val previousTopicId = topicId(previousIds, previousTopic.orEmpty())
        val currentTopicId = topicId(currentIds, message)
        val comparison = (hasComparisonCue(message) || intent == SocraticReplyFormatter.ConversationIntent.COMPARE) &&
                currentIds.size > 1
        val isNumericalToConcept = previousTopic != null &&
                Regex("""\d""").containsMatchIn(previousTopic) &&
                !Regex("""\d""").containsMatchIn(message) &&
                intent == SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
        val related = !isNumericalToConcept && (
                previousIds.intersect(currentIds).isNotEmpty() ||
                        (isContextDependentQuestion(message) &&
                                previousIds.any { it in THERMODYNAMICS_TOPICS } &&
                                currentIds.any { it in THERMODYNAMICS_TOPICS }) ||
                        (isContextDependentQuestion(message) && previousIds.isNotEmpty() && currentIds.isEmpty())
                )
        val isContextual = SocraticReplyFormatter.isContextualFollowUp(message)
        val hasCoreference = hasCoreferenceCue(message)
        val isCoreferenceFollowUp = previousTopic != null && currentIds.isEmpty() && hasCoreference
        val isAmbiguousReferent = previousTopic == null && currentIds.isEmpty() && hasCoreference
        val isShortTopiclessFollowUp = previousTopic != null &&
                currentIds.isEmpty() &&
                intent in setOf(
            SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
            SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION,
            SocraticReplyFormatter.ConversationIntent.CLARIFY_PREVIOUS_ANSWER,
            SocraticReplyFormatter.ConversationIntent.GIVE_HINT,
            SocraticReplyFormatter.ConversationIntent.CHECK_UNITS,
            SocraticReplyFormatter.ConversationIntent.CHECK_UNDERSTANDING
        ) &&
                SocraticReplyFormatter.normalizeForIntent(message).split(' ').count { it.isNotBlank() } <= 7
        val transition = when {
            comparison -> TopicTransition.NEW_COMPARISON
            isContextual || isCoreferenceFollowUp || isShortTopiclessFollowUp -> TopicTransition.FOLLOW_UP
            isContextDependentQuestion(message) && previousTopic != null && currentIds.isEmpty() ->
                TopicTransition.FOLLOW_UP

            related && intent != SocraticReplyFormatter.ConversationIntent.NEW_QUESTION ->
                TopicTransition.FOLLOW_UP

            related && isContextDependentQuestion(message) -> TopicTransition.FOLLOW_UP
            related -> TopicTransition.SAME_TOPIC_NEW_QUESTION
            currentIds.isEmpty() -> TopicTransition.NEW_TOPIC
            else -> TopicTransition.NEW_TOPIC
        }
        val resolvedTopic = if (
            transition == TopicTransition.FOLLOW_UP &&
            previousTopic != null &&
            (currentIds.isEmpty() || previousIds.intersect(currentIds).isNotEmpty())
        ) {
            previousTopic
        } else {
            message
        }
        val resolvedTopicIds = if (transition == TopicTransition.FOLLOW_UP && currentIds.isEmpty()) {
            previousIds
        } else {
            currentIds
        }
        val resolvedReferent = if (transition == TopicTransition.FOLLOW_UP && previousTopic != null) {
            previousTopic
        } else {
            message
        }
        return ConversationTopicResolution(
            activeTopicBefore = previousTopic,
            previousTopicId = previousTopicId,
            currentTopicId = currentTopicId,
            resolvedTopic = resolvedTopic,
            transition = transition,
            preserveResponseRequirements = transition == TopicTransition.FOLLOW_UP &&
                    (currentIds.isEmpty() || previousIds.intersect(currentIds).isNotEmpty()),
            isCoreferenceFollowUp = isCoreferenceFollowUp,
            resolvedReferent = resolvedReferent,
            resolvedTopicIds = resolvedTopicIds,
            broadTopic = broadTopicFor(resolvedTopicIds),
            isAmbiguousReferent = isAmbiguousReferent
        )
    }

    fun resolveSemanticTopics(text: String): Set<String> = topicIds(text)

    fun areTopicsRelated(topicsA: Set<String>, topicsB: Set<String>): Boolean {
        if (topicsA.isEmpty() || topicsB.isEmpty()) return false
        if (topicsA.intersect(topicsB).isNotEmpty()) return true
        return RELATED_TOPIC_GROUPS.any { group ->
            topicsA.any { it in group } && topicsB.any { it in group }
        }
    }

    private fun topicIds(message: String): Set<String> {
        val normalized = SocraticReplyFormatter.normalizeForIntent(message)
            .replace(Regex("""\blen\s+xo\b"""), "lenz")
        return buildSet {
            // THERM & TEMPERATURE
            if ("brown" in normalized || "hat phan" in normalized) add(BROWNIAN_MOTION)
            if ("chuyen dong nhiet" in normalized) add(THERMAL_MOTION)
            if (isSecondLaw(normalized)) add(SECOND_LAW)
            if (isFirstLaw(normalized) ||
                ("nen khi" in normalized && ("nhiet do tang" in normalized || "tang len" in normalized)) ||
                (("nhan cong" in normalized || "truyen nhiet" in normalized || "toa nhiet" in normalized) &&
                        ("khi" in normalized || " j" in normalized))
            ) {
                add(FIRST_LAW)
            }
            if (listOf("nhiet dung rieng", "q mc", "mc delta t", "mcdeltat").any(normalized::contains)) {
                add(SPECIFIC_HEAT)
            }
            if (listOf("nhiet nong chay", "nhiet hoa hoi", "nong chay", "hoa hoi", "chuyen the", "dang soi")
                    .any(normalized::contains)
            ) {
                add(LATENT_HEAT)
            }
            if ("nhiet luong" in normalized) add(THERMODYNAMIC_ENERGY)
            if ("noi nang" in normalized && "nhiet luong" !in normalized && !isFirstLaw(normalized)) {
                add(INTERNAL_ENERGY)
            } else if ("noi nang" in normalized && hasComparisonCue(message)) {
                add(INTERNAL_ENERGY)
            }

            // GAS
            if (listOf("dang nhiet", "dang ap", "dang tich", "dang qua trinh", "boyle", "charles")
                    .any(normalized::contains) &&
                !listOf("khoi luong rieng", "khinh khi cau", "mat do phan tu").any(normalized::contains)
            ) {
                add(ISOPROCESS)
            }
            if (listOf(
                    "ap suat khi", "ap suat chat khi", "ap suat tang", "thuyet dong hoc phan tu",
                    "khoi luong rieng", "khinh khi cau", "mat do phan tu", "ap suat dong hoc",
                    "chuyen dong phan tu khi"
                ).any(normalized::contains)
            ) {
                add(GAS_KINETIC_PRESSURE)
            }
            if (listOf("khi li tuong", "khi ly tuong", "phuong trinh trang thai", "pv nrt", "hang so r", "hang so khi")
                    .any(normalized::contains)
            ) {
                add(IDEAL_GAS_EQUATION)
            }
            if (PhysicsTermResolver.resolve(message).isTemperatureKelvinContext) {
                add(TEMPERATURE_SCALE)
            }

            // MAG
            if (listOf("lorentz", "dien tich chuyen dong", "hat mang dien").any(normalized::contains)) {
                add(LORENTZ_FORCE)
            }
            if (containsWholePhrase(normalized, "luc tu") ||
                listOf("luc ampe", "ban tay trai", "day dan mang dong", "bilsin", "doan day")
                    .any(normalized::contains)
            ) {
                add(MAGNETIC_FORCE)
            }
            if (listOf("cam ung dien tu", "faraday", "lenz", "suat dien dong cam ung", "dong dien cam ung")
                    .any(normalized::contains)
            ) {
                add(ELECTROMAGNETIC_INDUCTION)
            }
            if (listOf("tu thong", "bs cos", "bscos").any(normalized::contains)) {
                add(MAGNETIC_FLUX)
            }
            if (listOf(
                    "xoay chieu", "gia tri hieu dung", "cuong do hieu dung", "dong dien hieu dung",
                    "truyen tai dien", "may phat dien", "gia tri cuc dai"
                ).any(normalized::contains)
            ) {
                add(ALTERNATING_CURRENT)
            }
            if (listOf("tu truong", "duong suc tu", "cam ung tu", "nam tay phai").any(normalized::contains) &&
                none {
                    it in setOf(
                        LORENTZ_FORCE,
                        MAGNETIC_FORCE,
                        ELECTROMAGNETIC_INDUCTION,
                        MAGNETIC_FLUX,
                        ALTERNATING_CURRENT
                    )
                }
            ) {
                add(MAGNETIC_FIELD)
            } else if (listOf("tu truong", "cam ung tu", "nam tay phai").any(normalized::contains) && hasComparisonCue(
                    message
                )
            ) {
                add(MAGNETIC_FIELD)
            }

            // NUC
            if (listOf("do hut khoi", "cau truc hat nhan", "luc hat nhan", "nucleon").any(normalized::contains)) {
                add(NUCLEAR_STRUCTURE)
            }
            if ("nang luong lien ket" in normalized) {
                add(BINDING_ENERGY)
            }
            if (listOf("phan ung hat nhan", "phan hach", "nhiet hach").any(normalized::contains)) {
                add(NUCLEAR_REACTION)
            }
            if (listOf(
                    "phong xa",
                    "chu ki ban ra",
                    "chu ky ban ra",
                    "hang so phan ra",
                    "so hat con lai",
                    "so hat chua phan ra",
                    "phan ra"
                )
                    .any(normalized::contains)
            ) {
                add(RADIOACTIVITY)
            } else if ("hat nhan" in normalized &&
                none { it in setOf(NUCLEAR_STRUCTURE, BINDING_ENERGY, NUCLEAR_REACTION, RADIOACTIVITY) }
            ) {
                add(NUCLEAR_STRUCTURE)
            }

            // Out-of-KG modern physics
            if (listOf("quang dien", "photon", "cong thoat", "gioi han quang dien").any(normalized::contains)) {
                add(PHOTOELECTRIC_EFFECT)
            }
        }
    }

    private fun topicId(topicIds: Set<String>, message: String): String? {
        if (topicIds.isEmpty()) return null
        return if (hasComparisonCue(message) && topicIds.size > 1) {
            "comparison:${topicIds.sorted().joinToString("+")}"
        } else {
            topicIds.first()
        }
    }

    private fun isFirstLaw(normalized: String): Boolean =
        listOf(
            "nguyen li 1", "nguyen ly 1", "nguyen li i", "nguyen ly i",
            "nguyen li thu nhat", "nguyen ly thu nhat",
            "nguyen tac 1", "first law", "delta u"
        ).any { marker -> containsWholePhrase(normalized, marker) }

    private fun isSecondLaw(normalized: String): Boolean =
        listOf(
            "nguyen li 2", "nguyen ly 2", "nguyen li ii", "nguyen ly ii",
            "nguyen li thu hai", "nguyen ly thu hai",
            "nguyen tac 2", "second law"
        ).any { marker -> containsWholePhrase(normalized, marker) }

    private fun containsWholePhrase(text: String, phrase: String): Boolean =
        Regex("""\b${Regex.escape(phrase)}\b""").containsMatchIn(text)

    private fun hasComparisonCue(message: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(message)
        return listOf("so sanh", "phan biet", "khac biet", "khac nhau", "compare").any(normalized::contains)
    }

    fun broadTopicFor(topicIds: Set<String>, nodeId: String? = null): String? {
        val first = topicIds.firstOrNull()
        return when {
            first in setOf(
                BROWNIAN_MOTION, THERMAL_MOTION, FIRST_LAW, SECOND_LAW,
                THERMODYNAMIC_ENERGY, INTERNAL_ENERGY, SPECIFIC_HEAT, LATENT_HEAT, TEMPERATURE_SCALE
            ) -> "THERMODYNAMICS"
            first in setOf(ISOPROCESS, IDEAL_GAS_EQUATION, GAS_KINETIC_PRESSURE) -> "IDEAL_GAS"
            first in setOf(
                MAGNETIC_FIELD, MAGNETIC_FORCE, LORENTZ_FORCE,
                MAGNETIC_FLUX, ELECTROMAGNETIC_INDUCTION, ALTERNATING_CURRENT
            ) -> "ELECTROMAGNETISM"
            first in setOf(NUCLEAR_STRUCTURE, BINDING_ENERGY, NUCLEAR_REACTION, RADIOACTIVITY) -> "NUCLEAR_PHYSICS"
            nodeId?.startsWith("TH12_") == true -> "THERMODYNAMICS"
            nodeId?.startsWith("GAS12_") == true -> "IDEAL_GAS"
            nodeId?.startsWith("MAG12_") == true -> "ELECTROMAGNETISM"
            nodeId?.startsWith("NUC12_") == true -> "NUCLEAR_PHYSICS"
            else -> null
        }
    }

    private fun hasCoreferenceCue(message: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(message)
        if (COREFERENCE_PHRASES.any(normalized::contains)) return true
        val words = normalized.split(' ').filter(String::isNotBlank)
        val hasPronoun = "no" in words || "chung" in words || "nay" in words || "do" in words
        val hasFollowUpCue = COREFERENCE_FOLLOW_UP_CUES.any(normalized::contains)
        return hasPronoun && hasFollowUpCue
    }

    private fun isContextDependentQuestion(message: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(message)
        return listOf(
            "vay ", "the ", "con ", "dieu nay", "co phai", "nhu vay",
            "does that", "is that", "what about"
        ).any(normalized::contains)
    }

    private val COREFERENCE_PHRASES = listOf(
        "cua chung", "chung la gi", "chung gom", "ve chung",
        "cua no", "no la gi", "ve no",
        "dieu do", "dieu nay", "truong hop tren", "hien tuong tren",
        "qua trinh tren", "cac qua trinh tren", "dai luong tren",
        "tai sao lai nhu vay", "vi sao lai nhu vay", "con dieu kien thi sao"
    )
    private val COREFERENCE_FOLLOW_UP_CUES = listOf(
        "bieu thuc", "cong thuc", "don vi", "ten", "dieu kien", "y nghia",
        "vi du", "giai thich", "tai sao", "vi sao", "so sanh", "phan biet", "tinh chat", "dac diem"
    )
    private const val BROWNIAN_MOTION = "brownian_motion"
    private const val THERMAL_MOTION = "thermal_motion"
    private const val TEMPERATURE_SCALE = "temperature_scale"
    private const val FIRST_LAW = "thermodynamics_first_law"
    private const val SECOND_LAW = "thermodynamics_second_law"
    private const val THERMODYNAMIC_ENERGY = "thermodynamics_energy"
    private const val INTERNAL_ENERGY = "internal_energy"
    private const val SPECIFIC_HEAT = "specific_heat"
    private const val LATENT_HEAT = "latent_heat"
    private const val ISOPROCESS = "isoprocess"
    private const val IDEAL_GAS_EQUATION = "ideal_gas_equation"
    private const val GAS_KINETIC_PRESSURE = "gas_kinetic_pressure"
    private const val MAGNETIC_FIELD = "magnetic_field"
    private const val MAGNETIC_FORCE = "magnetic_force"
    private const val LORENTZ_FORCE = "lorentz_force"
    private const val MAGNETIC_FLUX = "magnetic_flux"
    private const val ELECTROMAGNETIC_INDUCTION = "electromagnetic_induction"
    private const val ALTERNATING_CURRENT = "alternating_current"
    private const val NUCLEAR_STRUCTURE = "nuclear_structure"
    private const val BINDING_ENERGY = "binding_energy"
    private const val NUCLEAR_REACTION = "nuclear_reaction"
    private const val RADIOACTIVITY = "radioactivity"
    private const val PHOTOELECTRIC_EFFECT = "photoelectric_effect"
    private val THERMODYNAMICS_TOPICS = setOf(
        FIRST_LAW,
        SECOND_LAW,
        THERMODYNAMIC_ENERGY,
        INTERNAL_ENERGY,
        SPECIFIC_HEAT,
        LATENT_HEAT,
        TEMPERATURE_SCALE
    )
    private val RELATED_TOPIC_GROUPS = listOf(
        setOf(BROWNIAN_MOTION, THERMAL_MOTION),
        setOf(INTERNAL_ENERGY, THERMAL_MOTION),
        setOf(FIRST_LAW, THERMODYNAMIC_ENERGY, INTERNAL_ENERGY),
        setOf(SPECIFIC_HEAT, LATENT_HEAT, THERMODYNAMIC_ENERGY, TEMPERATURE_SCALE),
        setOf(ISOPROCESS, IDEAL_GAS_EQUATION, GAS_KINETIC_PRESSURE, TEMPERATURE_SCALE),
        setOf(MAGNETIC_FIELD, MAGNETIC_FORCE, LORENTZ_FORCE),
        setOf(MAGNETIC_FIELD, MAGNETIC_FLUX, ELECTROMAGNETIC_INDUCTION, ALTERNATING_CURRENT),
        setOf(NUCLEAR_STRUCTURE, BINDING_ENERGY, NUCLEAR_REACTION, RADIOACTIVITY)
    )
}
