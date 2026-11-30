package formalcontracts.policy

import kotlinx.serialization.Serializable

/**
 * Controls which sources of information may appear in the LLM prompt.
 *
 * For Regular contracts, the safe default is [PromptMode.ContractOnly] with
 * [forbiddenSources] containing all sources that could introduce unbounded content.
 *
 * @param mode How the prompt is constructed.
 * @param includedSlots Slot names whose values may be serialized into the prompt.
 * @param allowSystemPrompt Whether a fixed system prompt is permitted.
 * @param allowLastNMessages If non-null, the last N messages may be appended to the prompt.
 * @param allowRawToolResults Whether raw (un-abstracted) tool output may appear in the prompt.
 * @param allowRawToolTranscripts Whether raw tool call transcripts may appear in the prompt.
 * @param allowHistoryCompression Whether compressed summaries of message history are allowed.
 * @param allowStructuredOutputOnly Whether only structured (schema-validated) output is accepted.
 * @param forbiddenSources Sources that must not contribute any content to the prompt.
 */
@Serializable
public data class PromptPolicy(
    val mode: PromptMode = PromptMode.ContractOnly,
    val includedSlots: Set<String> = emptySet(),
    val allowSystemPrompt: Boolean = true,
    val allowLastNMessages: Int? = null,
    val allowRawToolResults: Boolean = false,
    val allowRawToolTranscripts: Boolean = false,
    val allowHistoryCompression: Boolean = false,
    val allowStructuredOutputOnly: Boolean = true,
    val forbiddenSources: Set<PromptSource> = PromptSource.allUnbounded()
) {
    public companion object {
        /** Strictest policy: contract-derived slots only, all unbounded sources forbidden. */
        public val Regular: PromptPolicy = PromptPolicy(
            mode = PromptMode.ContractOnly,
            allowRawToolResults = false,
            allowRawToolTranscripts = false,
            allowHistoryCompression = false,
            forbiddenSources = PromptSource.allUnbounded()
        )

        /** Permissive policy suitable for TC agents (no restrictions enforced). */
        public val Unrestricted: PromptPolicy = PromptPolicy(
            mode = PromptMode.FullHistory,
            allowRawToolResults = true,
            allowRawToolTranscripts = true,
            allowHistoryCompression = true,
            forbiddenSources = emptySet()
        )
    }
}

/** Describes how the LLM prompt is assembled from available information. */
@Serializable
public enum class PromptMode {
    /** Prompt is built exclusively from declared finite slots and allowed constants. */
    ContractOnly,

    /** Prompt appends the last N messages (see [PromptPolicy.allowLastNMessages]). */
    LastNMessages,

    /** Prompt includes the complete interaction history — generally not Regular-safe. */
    FullHistory,

    /** Prompt construction is controlled by custom logic outside the contract. */
    Custom
}

/**
 * Identifies a source of content that may or may not be permitted in the LLM prompt.
 *
 * Sources that can inject unbounded content into the prompt are unsafe for Regular contracts
 * unless the content is first abstracted into a declared finite slot.
 */
@Serializable
public enum class PromptSource {
    /** Full raw interaction history appended to the prompt. */
    FullHistory,

    /** Raw (un-abstracted) result bytes/strings from a tool call. */
    RawToolResult,

    /** Full tool call transcript including arguments and results. */
    RawToolTranscript,

    /** Loaded AgentMemory facts inserted verbatim into the prompt. */
    AgentMemory,

    /** Retrieved LongTermMemory records inserted into the prompt. */
    LongTermMemory,

    /** Restored persistence checkpoint (including message history) inserted into the prompt. */
    PersistenceCheckpoint,

    /** Arbitrary file-system content read into the prompt. */
    FileSystem,

    /** Raw MCP tool output inserted into the prompt. */
    MCPToolOutput,

    /** Content from a custom external store inserted into the prompt. */
    CustomExternalStore;

    public companion object {
        /** Returns all sources that introduce potentially unbounded content. */
        public fun allUnbounded(): Set<PromptSource> = setOf(
            FullHistory,
            RawToolResult,
            RawToolTranscript,
            AgentMemory,
            LongTermMemory,
            PersistenceCheckpoint,
            FileSystem,
            MCPToolOutput,
            CustomExternalStore
        )
    }
}
