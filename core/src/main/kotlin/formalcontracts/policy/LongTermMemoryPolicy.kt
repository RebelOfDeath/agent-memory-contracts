package formalcontracts.policy

import formalcontracts.model.FormalDomain
import kotlinx.serialization.Serializable

/**
 * Governs how the agent may use the long-term memory (retrieval) feature of the host framework.
 *
 * For Regular contracts:
 * - Both [retrieval] and [ingestion] must be [MemoryAccess.Disabled] or [MemoryAccess.Abstracted].
 * - [allowPromptAugmentation] must be false unless retrieved records are finite-abstracted into
 *   declared slots before reaching the LLM prompt.
 *
 * Note: [MemoryAccess.Automatic] with [allowPromptAugmentation] == true injects raw retrieved
 * records into the prompt, which is TC-unsafe regardless of [maxRetrievedRecords].
 * Bounding the number of records does not bound their content.
 *
 * @param retrieval How retrieved records are accessed.
 * @param ingestion How conversation content is persisted into the store.
 * @param allowPromptAugmentation Whether retrieved records may be appended to the LLM prompt.
 * @param requireFiniteRetrievalAbstractor Whether an explicit finite abstractor is required.
 * @param allowedNamespaces LTM namespaces the agent is allowed to read from or write to.
 * @param maxRetrievedRecords Upper bound on the number of records retrieved per query.
 * @param retrievedRecordDomain Declared finite domain for the abstracted retrieval result.
 */
@Serializable
public data class LongTermMemoryPolicy(
    val retrieval: MemoryAccess = MemoryAccess.Disabled,
    val ingestion: MemoryAccess = MemoryAccess.Disabled,
    val allowPromptAugmentation: Boolean = false,
    val requireFiniteRetrievalAbstractor: Boolean = false,
    val allowedNamespaces: Set<String> = emptySet(),
    val maxRetrievedRecords: Int? = null,
    val retrievedRecordDomain: FormalDomain? = null
) {
    public companion object {
        /** LTM completely disabled. Safe for Regular contracts. */
        public val Disabled: LongTermMemoryPolicy = LongTermMemoryPolicy()

        /** LTM with automatic retrieval augmenting the prompt — TC-unsafe. */
        public val AutomaticAugmentation: LongTermMemoryPolicy = LongTermMemoryPolicy(
            retrieval = MemoryAccess.Automatic,
            ingestion = MemoryAccess.Automatic,
            allowPromptAugmentation = true
        )
    }
}

/**
 * Controls whether and how a memory operation (retrieval or ingestion) is permitted.
 */
@Serializable
public enum class MemoryAccess {
    /** Operation is completely disabled. */
    Disabled,

    /** Operation may only be triggered by an explicit agent action, not automatically. */
    ManualOnly,

    /**
     * Operation runs automatically on each turn. For retrieval with prompt augmentation,
     * this injects raw records into the prompt and is TC-unsafe for Regular contracts.
     */
    Automatic,

    /**
     * Operation is permitted, but results must be passed through a declared finite abstractor
     * before influencing control or reaching the prompt.
     */
    Abstracted
}
