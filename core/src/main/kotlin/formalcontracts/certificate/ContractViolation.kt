package formalcontracts.certificate

import kotlinx.serialization.Serializable

/**
 * Identifies a specific kind of conformance failure discovered during static checking.
 *
 * Each code maps to a distinct paper concept: unbounded memory source, forbidden access
 * mode, missing abstraction, or structural constraint violation.
 */
@Serializable
public enum class ContractViolationCode {
    // Graph conformance
    UNDECLARED_NODE,
    UNDECLARED_TOOL,

    // Slot / domain issues
    SLOT_UNBOUNDED_DOMAIN,

    // Prompt policy violations
    PROMPT_FULL_HISTORY_FORBIDDEN,
    PROMPT_RAW_TOOL_RESULT_FORBIDDEN,
    PROMPT_RAW_TOOL_TRANSCRIPT_FORBIDDEN,
    PROMPT_LONG_TERM_MEMORY_FORBIDDEN,
    PROMPT_AGENT_MEMORY_FORBIDDEN,
    PROMPT_PERSISTENCE_CHECKPOINT_FORBIDDEN,

    // AgentMemory violations
    AGENT_MEMORY_LOAD_ALL_FORBIDDEN,
    AGENT_MEMORY_AUTO_DETECT_FORBIDDEN,
    AGENT_MEMORY_UNRESTRICTED_MODE,
    AGENT_MEMORY_FACT_UNBOUNDED_DOMAIN,

    // LongTermMemory violations
    LONG_TERM_MEMORY_AUTO_RETRIEVAL_FORBIDDEN,
    LONG_TERM_MEMORY_AUTO_INGESTION_FORBIDDEN,
    LONG_TERM_MEMORY_PROMPT_AUGMENTATION_FORBIDDEN,

    // Persistence violations
    PERSISTENCE_FULL_CHECKPOINT_FORBIDDEN,
    PERSISTENCE_MESSAGE_HISTORY_FORBIDDEN,

    // Stack / call-return violations
    STACK_RANDOM_ACCESS_FORBIDDEN,
    STACK_UNMATCHED_RETURN,
    CALL_RETURN_LABEL_MISMATCH,
    MULTIPLE_UNBOUNDED_STACKS,

    // Structural
    PARALLEL_EXECUTION_UNMODELED,
    UNKNOWN_CONTROL_RELEVANT_STATE,
    MISSING_TOOL_CONTRACT,
    MISSING_STACK_CONTRACT,
    MISSING_CALL_RETURN_CONTRACT,

    // Model extraction / PRISM export
    OUTCOME_UNDECLARED_NODE,
    OUTCOME_UNDECLARED_SLOT,

    /** A tool outcome assigns a value that is not in the slot's declared domain. */
    OUTCOME_INVALID_SLOT_VALUE,

    /** A guard or property refers to an undeclared slot, value, node, or action. */
    UNRESOLVED_REFERENCE
}

/** Importance of a [ContractViolation]. */
@Serializable
public enum class Severity {
    /** Blocks certification; must be resolved before the contract can be certified. */
    Error,

    /** Does not block certification but should be reviewed. */
    Warning,

    /** Informational note; no action required. */
    Info
}

/**
 * A single conformance failure or warning produced by [formalcontracts.checker.FormalConformanceChecker].
 *
 * @param code Machine-readable violation category.
 * @param severity Whether this blocks certification or is advisory.
 * @param message Human-readable description of the violation.
 * @param repairSuggestion Optional concrete action the developer can take to fix the violation.
 */
@Serializable
public data class ContractViolation(
    val code: ContractViolationCode,
    val severity: Severity,
    val message: String,
    val repairSuggestion: String? = null
)

/** A non-blocking note produced alongside a certificate. */
@Serializable
public data class ContractWarning(val message: String)
