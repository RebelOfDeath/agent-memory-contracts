package formalcontracts.certificate

import formalcontracts.model.MemoryClass
import kotlinx.serialization.Serializable

/**
 * The output of [formalcontracts.checker.FormalConformanceChecker].
 *
 * A certificate records the determined [classification], the [status] of verification,
 * any [violations] (errors or warnings), and the computed upper bound on the abstract
 * state-space size for Regular contracts.
 *
 * @param contractId Identifies the [formalcontracts.contract.FormalContract] that was checked.
 * @param classification The memory class determined by the checker.
 * @param status Overall certification outcome.
 * @param stateSpaceBound For Regular contracts, the product of all slot domain sizes times the
 *        number of graph nodes, giving an upper bound on the abstract state space. Null for
 *        non-Regular classifications or when the bound is not computable.
 * @param violations All conformance errors and warnings found during checking.
 * @param warnings Non-blocking observations that do not affect certification.
 * @param repairSuggestions Consolidated list of suggested fixes.
 */
@Serializable
public data class FormalCertificate(
    val contractId: String,
    val classification: MemoryClass,
    val status: CertificateStatus,
    val stateSpaceBound: Long? = null,
    val violations: List<ContractViolation> = emptyList(),
    val warnings: List<ContractWarning> = emptyList(),
    val repairSuggestions: List<String> = emptyList()
) {
    /** Returns true if the contract has been certified (possibly with warnings). */
    public val isCertified: Boolean
        get() = status == CertificateStatus.Certified || status == CertificateStatus.CertifiedWithWarnings

    /** Returns all violations with [Severity.Error]. */
    public val errors: List<ContractViolation>
        get() = violations.filter { it.severity == Severity.Error }

    /**
     * Produces a human-readable summary suitable for logging.
     */
    public fun summary(): String = buildString {
        appendLine("=== Formal Contract Certificate ===")
        appendLine("Contract   : $contractId")
        appendLine("Class      : $classification")
        appendLine("Status     : $status")
        if (stateSpaceBound != null) appendLine("State bound: $stateSpaceBound")
        if (violations.isNotEmpty()) {
            appendLine("Violations :")
            violations.forEach { v ->
                appendLine("  [${v.severity}] ${v.code}: ${v.message}")
                if (v.repairSuggestion != null) appendLine("    => ${v.repairSuggestion}")
            }
        }
        if (repairSuggestions.isNotEmpty()) {
            appendLine("Repair suggestions:")
            repairSuggestions.forEach { appendLine("  - $it") }
        }
    }
}

/** Overall outcome of a conformance check. */
@Serializable
public enum class CertificateStatus {
    /** All checks passed; contract is fully certified for the claimed memory class. */
    Certified,

    /** All error-level checks passed, but warnings are present. */
    CertifiedWithWarnings,

    /** One or more error-level violations prevent certification. */
    Rejected,

    /** Classification could not be determined (e.g., unknown memory class claimed). */
    Unknown
}
