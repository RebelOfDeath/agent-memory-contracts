package formalcontracts.checker

import formalcontracts.certificate.CertificateStatus
import formalcontracts.certificate.ContractViolation
import formalcontracts.certificate.ContractViolationCode
import formalcontracts.certificate.ContractWarning
import formalcontracts.certificate.FormalCertificate
import formalcontracts.certificate.Severity
import formalcontracts.contract.ActionPredicate
import formalcontracts.contract.AndExpr
import formalcontracts.contract.EmitLabelAction
import formalcontracts.contract.FormalContract
import formalcontracts.contract.NodeInSet
import formalcontracts.contract.NotExpr
import formalcontracts.contract.OrExpr
import formalcontracts.contract.PropertyExpression
import formalcontracts.contract.SlotEquals
import formalcontracts.model.BoolDomain
import formalcontracts.model.EnumDomain
import formalcontracts.model.FiniteSymbolDomain
import formalcontracts.model.FormalDomain
import formalcontracts.model.IntRangeDomain
import formalcontracts.model.MemoryClass
import formalcontracts.model.UnboundedStringDomain
import formalcontracts.policy.AgentMemoryMode
import formalcontracts.policy.MemoryAccess
import formalcontracts.policy.PersistenceMode
import formalcontracts.policy.PromptMode
import formalcontracts.policy.PromptSource

/**
 * Statically checks a [FormalContract] and produces a [FormalCertificate].
 *
 * The checker operates in two stages:
 * 1. **Class-specific structural checks** — verifies that the contract's declared policies and
 *    constraints are consistent with the claimed [MemoryClass].
 * 2. **State-space estimation** — for Regular contracts, computes the upper bound on the
 *    number of abstract states as the product of all slot domain sizes times the node count.
 *
 * Violations with [Severity.Error] result in [CertificateStatus.Rejected].
 * Violations with [Severity.Warning] result in [CertificateStatus.CertifiedWithWarnings].
 * A clean check (no violations) results in [CertificateStatus.Certified].
 *
 * ## Usage
 * ```kotlin
 * val checker = FormalConformanceChecker()
 * val certificate = checker.check(bookingContract)
 * println(certificate.summary())
 * ```
 */
public class FormalConformanceChecker {

    /**
     * Checks the given [contract] and returns a [FormalCertificate] describing the outcome.
     *
     * The check is purely static; it does not require a running agent.
     */
    public fun check(contract: FormalContract): FormalCertificate {
        val violations = mutableListOf<ContractViolation>()
        val warnings = mutableListOf<ContractWarning>()

        when (contract.memoryClass) {
            MemoryClass.Regular -> checkRegular(contract, violations, warnings)
            MemoryClass.StackScoped -> checkStackScoped(contract, violations, warnings)
            MemoryClass.CallReturn -> checkCallReturn(contract, violations, warnings)
            MemoryClass.TC -> checkTC(contract, violations, warnings)
            MemoryClass.Unknown -> {
                violations += error(
                    ContractViolationCode.UNKNOWN_CONTROL_RELEVANT_STATE,
                    "Memory class is Unknown; set memoryClass to Regular, StackScoped, CallReturn, or TC.",
                    "Assign a concrete MemoryClass value in the formalContract { } builder."
                )
            }
        }

        val status = when {
            contract.memoryClass == MemoryClass.Unknown -> CertificateStatus.Unknown
            violations.any { it.severity == Severity.Error } -> CertificateStatus.Rejected
            violations.isNotEmpty() || warnings.isNotEmpty() -> CertificateStatus.CertifiedWithWarnings
            else -> CertificateStatus.Certified
        }

        val stateSpaceBound = if (contract.memoryClass == MemoryClass.Regular && status != CertificateStatus.Rejected) {
            computeRegularStateBound(contract)
        } else null

        val repairs = violations.mapNotNull { it.repairSuggestion }.distinct()

        return FormalCertificate(
            contractId = contract.id,
            classification = contract.memoryClass,
            status = status,
            stateSpaceBound = stateSpaceBound,
            violations = violations.toList(),
            warnings = warnings.toList(),
            repairSuggestions = repairs
        )
    }

    // -----------------------------------------------------------------------
    // Regular checks
    // -----------------------------------------------------------------------

    private fun checkRegular(
        contract: FormalContract,
        violations: MutableList<ContractViolation>,
        warnings: MutableList<ContractWarning>
    ) {
        checkSlotsFinite(contract, violations)
        checkPromptPolicyRegular(contract, violations)
        checkAgentMemoryRegular(contract, violations)
        checkLongTermMemoryRegular(contract, violations)
        checkPersistenceRegular(contract, violations)
        checkToolDeclarations(contract, violations, warnings)
    }

    private fun checkSlotsFinite(
        contract: FormalContract,
        violations: MutableList<ContractViolation>
    ) {
        for (slot in contract.slots) {
            if (!slot.domain.isFinite) {
                violations += error(
                    ContractViolationCode.SLOT_UNBOUNDED_DOMAIN,
                    "Slot '${slot.name}' has an unbounded domain (${slot.domain::class.simpleName}). " +
                        "Regular contracts require all control-relevant slots to have finite domains.",
                    "Replace UnboundedStringDomain with a finite domain (BoolDomain, EnumDomain, IntRangeDomain) " +
                        "or mark the slot as non-control-relevant and remove it from the contract."
                )
            }
        }
    }

    private fun checkPromptPolicyRegular(
        contract: FormalContract,
        violations: MutableList<ContractViolation>
    ) {
        val pp = contract.promptPolicy
        if (pp.mode == PromptMode.FullHistory) {
            violations += error(
                ContractViolationCode.PROMPT_FULL_HISTORY_FORBIDDEN,
                "PromptMode.FullHistory injects unbounded conversation history into the LLM prompt. " +
                    "This is not safe for Regular contracts.",
                "Use PromptMode.ContractOnly and build the prompt from declared finite slots only."
            )
        }
        if (pp.allowRawToolResults) {
            violations += error(
                ContractViolationCode.PROMPT_RAW_TOOL_RESULT_FORBIDDEN,
                "allowRawToolResults=true permits unbounded tool output to reach the LLM prompt.",
                "Set allowRawToolResults=false and insert only finite abstract result symbols into the prompt."
            )
        }
        if (pp.allowRawToolTranscripts) {
            violations += error(
                ContractViolationCode.PROMPT_RAW_TOOL_TRANSCRIPT_FORBIDDEN,
                "allowRawToolTranscripts=true permits raw tool call transcripts to reach the LLM prompt.",
                "Set allowRawToolTranscripts=false."
            )
        }
        if (pp.allowHistoryCompression) {
            violations += error(
                ContractViolationCode.PROMPT_FULL_HISTORY_FORBIDDEN,
                "allowHistoryCompression=true permits compressed (but unbounded) history summaries in the prompt.",
                "Set allowHistoryCompression=false. If summarization is needed, parse the summary into declared finite slots."
            )
        }
        val forbiddenFound = PromptSource.allUnbounded() - pp.forbiddenSources
        for (src in forbiddenFound) {
            val (code, repair) = when (src) {
                PromptSource.FullHistory ->
                    ContractViolationCode.PROMPT_FULL_HISTORY_FORBIDDEN to "Add PromptSource.FullHistory to forbiddenSources."
                PromptSource.RawToolResult ->
                    ContractViolationCode.PROMPT_RAW_TOOL_RESULT_FORBIDDEN to "Add PromptSource.RawToolResult to forbiddenSources."
                PromptSource.RawToolTranscript ->
                    ContractViolationCode.PROMPT_RAW_TOOL_TRANSCRIPT_FORBIDDEN to "Add PromptSource.RawToolTranscript to forbiddenSources."
                PromptSource.AgentMemory ->
                    ContractViolationCode.PROMPT_AGENT_MEMORY_FORBIDDEN to "Add PromptSource.AgentMemory to forbiddenSources."
                PromptSource.LongTermMemory ->
                    ContractViolationCode.PROMPT_LONG_TERM_MEMORY_FORBIDDEN to "Add PromptSource.LongTermMemory to forbiddenSources."
                PromptSource.PersistenceCheckpoint ->
                    ContractViolationCode.PROMPT_PERSISTENCE_CHECKPOINT_FORBIDDEN to "Add PromptSource.PersistenceCheckpoint to forbiddenSources."
                else ->
                    ContractViolationCode.UNKNOWN_CONTROL_RELEVANT_STATE to "Forbid $src in the prompt policy."
            }
            violations += error(
                code,
                "Prompt source $src is not in forbiddenSources. It may inject unbounded content into the LLM prompt.",
                repair
            )
        }
    }

    private fun checkAgentMemoryRegular(
        contract: FormalContract,
        violations: MutableList<ContractViolation>
    ) {
        val amp = contract.agentMemoryPolicy
        when (amp.mode) {
            AgentMemoryMode.Unrestricted -> {
                violations += error(
                    ContractViolationCode.AGENT_MEMORY_UNRESTRICTED_MODE,
                    "AgentMemoryMode.Unrestricted allows loading arbitrary facts, which is TC-unsafe.",
                    "Use AgentMemoryMode.Disabled or AgentMemoryMode.FiniteFactsOnly with declared finite domains."
                )
            }
            AgentMemoryMode.FiniteFactsOnly -> {
                if (amp.allowLoadAll) {
                    violations += error(
                        ContractViolationCode.AGENT_MEMORY_LOAD_ALL_FORBIDDEN,
                        "allowLoadAll=true may return an unbounded number of facts into the context.",
                        "Set allowLoadAll=false and load only facts declared in finiteFacts."
                    )
                }
                if (amp.allowAutoDetectFacts) {
                    violations += error(
                        ContractViolationCode.AGENT_MEMORY_AUTO_DETECT_FORBIDDEN,
                        "allowAutoDetectFacts=true parses unbounded history to infer facts.",
                        "Set allowAutoDetectFacts=false."
                    )
                }
                for ((factName, domain) in amp.finiteFacts) {
                    if (!domain.isFinite) {
                        violations += error(
                            ContractViolationCode.AGENT_MEMORY_FACT_UNBOUNDED_DOMAIN,
                            "AgentMemory fact '$factName' has an unbounded domain. Regular contracts require finite fact domains.",
                            "Replace the domain of '$factName' with a finite domain."
                        )
                    }
                }
            }
            AgentMemoryMode.Disabled -> Unit // always safe
        }
    }

    private fun checkLongTermMemoryRegular(
        contract: FormalContract,
        violations: MutableList<ContractViolation>
    ) {
        val ltm = contract.longTermMemoryPolicy
        if (ltm.retrieval == MemoryAccess.Automatic) {
            violations += error(
                ContractViolationCode.LONG_TERM_MEMORY_AUTO_RETRIEVAL_FORBIDDEN,
                "LongTermMemory automatic retrieval injects raw retrieved records into the execution context.",
                "Set retrieval=MemoryAccess.Disabled or retrieval=MemoryAccess.Abstracted with a declared finite domain."
            )
        }
        if (ltm.ingestion == MemoryAccess.Automatic) {
            violations += error(
                ContractViolationCode.LONG_TERM_MEMORY_AUTO_INGESTION_FORBIDDEN,
                "LongTermMemory automatic ingestion persists unbounded conversation content.",
                "Set ingestion=MemoryAccess.Disabled."
            )
        }
        if (ltm.allowPromptAugmentation && ltm.retrievedRecordDomain == null) {
            violations += error(
                ContractViolationCode.LONG_TERM_MEMORY_PROMPT_AUGMENTATION_FORBIDDEN,
                "allowPromptAugmentation=true without a finite retrievedRecordDomain injects unbounded retrieved content into the prompt.",
                "Declare a finite retrievedRecordDomain and set requireFiniteRetrievalAbstractor=true."
            )
        }
    }

    private fun checkPersistenceRegular(
        contract: FormalContract,
        violations: MutableList<ContractViolation>
    ) {
        val pp = contract.persistencePolicy
        if (pp.mode == PersistenceMode.FullCheckpointAllowed) {
            violations += error(
                ContractViolationCode.PERSISTENCE_FULL_CHECKPOINT_FORBIDDEN,
                "PersistenceMode.FullCheckpointAllowed stores raw message history, which is TC-unsafe.",
                "Use PersistenceMode.Disabled or PersistenceMode.AbstractStateOnly."
            )
        }
        if (pp.allowMessageHistoryInCheckpoint) {
            violations += error(
                ContractViolationCode.PERSISTENCE_MESSAGE_HISTORY_FORBIDDEN,
                "allowMessageHistoryInCheckpoint=true stores unbounded conversation history in the checkpoint.",
                "Set allowMessageHistoryInCheckpoint=false."
            )
        }
    }

    private fun checkToolDeclarations(
        contract: FormalContract,
        violations: MutableList<ContractViolation>,
        warnings: MutableList<ContractWarning>
    ) {
        if (contract.toolDeclarations.isEmpty() && contract.graphContract.nodes.size > 1) {
            warnings += ContractWarning(
                "No tool declarations found. If the agent uses tools, declare them with FormalToolDeclaration " +
                    "so the conformance checker can verify guards and the model extractor can build transitions."
            )
        }
        val declaredNodes = contract.graphContract.nodes
        val declaredSlots = contract.slots.map { it.name }.toSet()
        for ((name, decl) in contract.toolDeclarations) {
            for ((fieldName, domain) in decl.argsDomains) {
                if (!domain.isFinite) {
                    violations += error(
                        ContractViolationCode.SLOT_UNBOUNDED_DOMAIN,
                        "Tool '$name' argument field '$fieldName' has an unbounded domain. " +
                            "Regular contracts require all control-relevant arguments to be abstracted to finite domains.",
                        "Declare a finite argDomain for '$fieldName' in the tool contract for '$name'."
                    )
                }
            }
            for ((fieldName, domain) in decl.resultDomains) {
                if (!domain.isFinite) {
                    violations += error(
                        ContractViolationCode.SLOT_UNBOUNDED_DOMAIN,
                        "Tool '$name' result field '$fieldName' has an unbounded domain.",
                        "Declare a finite resultDomain for '$fieldName' in the tool contract for '$name'."
                    )
                }
            }
            for (nodeName in decl.allowedNodes) {
                if (nodeName !in declaredNodes) {
                    violations += error(
                        ContractViolationCode.UNDECLARED_NODE,
                        "Tool '$name' is restricted to node '$nodeName', which is not declared in the graph contract.",
                        "Add node(\"$nodeName\") to the graph { } block, or correct the node name in at(...)."
                    )
                }
            }
            val rejectTarget = (decl.onRejected as? EmitLabelAction)?.nextNode
            if (rejectTarget != null && rejectTarget !in declaredNodes) {
                violations += error(
                    ContractViolationCode.UNDECLARED_NODE,
                    "Tool '$name' rejection moves to node '$rejectTarget', which is not declared in the graph contract.",
                    "Add node(\"$rejectTarget\") or terminal(\"$rejectTarget\") to the graph { } block."
                )
            }
            for (outcome in decl.outcomes) {
                // Validate nextNode references a declared graph node
                val targetNode = outcome.nextNode
                if (targetNode != null && targetNode !in declaredNodes) {
                    violations += error(
                        ContractViolationCode.OUTCOME_UNDECLARED_NODE,
                        "Tool '$name' outcome '${outcome.name}' references nextNode '$targetNode' " +
                            "which is not declared in the graph contract.",
                        "Add node(\"$targetNode\") to the graph { } block, or correct the nextNode name."
                    )
                }
                // Validate slotUpdate slot names
                for (slotName in outcome.slotUpdates.keys) {
                    val slotDomain = contract.slot(slotName)?.domain
                    val assigned = outcome.slotUpdates.getValue(slotName)
                    if (slotDomain != null && !isValidValue(slotDomain, assigned)) {
                        violations += error(
                            ContractViolationCode.OUTCOME_INVALID_SLOT_VALUE,
                            "Tool '$name' outcome '${outcome.name}' assigns '$assigned' to slot '$slotName', " +
                                "which is not a value of the slot's domain.",
                            "Use a value from the declared domain of '$slotName'."
                        )
                    }
                    if (slotName !in declaredSlots) {
                        violations += error(
                            ContractViolationCode.OUTCOME_UNDECLARED_SLOT,
                            "Tool '$name' outcome '${outcome.name}' updates slot '$slotName' " +
                                "which is not declared in the contract's slot list.",
                            "Add a slot declaration for '$slotName' in the slots { } block, " +
                                "or correct the slot name in the outcome."
                        )
                    }
                }
            }
        }
        checkReferences(contract, violations)
    }

    // -----------------------------------------------------------------------
    // StackScoped checks
    // -----------------------------------------------------------------------

    /**
     * Checks that every guard and property refers only to declared slots, domain values, nodes,
     * and actions. The PRISM exporter translates an unresolved reference to `false`, which would
     * silently disable a guard or make a safety property hold trivially.
     */
    private fun checkReferences(
        contract: FormalContract,
        violations: MutableList<ContractViolation>
    ) {
        val nodes = contract.graphContract.nodes
        val actions = contractActions(contract)

        fun visit(expr: PropertyExpression, where: String) {
            when (expr) {
                is ActionPredicate -> if (expr.actionName !in actions) {
                    violations += error(
                        ContractViolationCode.UNRESOLVED_REFERENCE,
                        "$where refers to action '${expr.actionName}', which is not a declared tool, " +
                            "rejection label, or edge action.",
                        "Use one of: ${actions.sorted().joinToString()}."
                    )
                }
                is SlotEquals -> {
                    val slot = contract.slot(expr.slotName)
                    if (slot == null) {
                        violations += error(
                            ContractViolationCode.UNRESOLVED_REFERENCE,
                            "$where refers to slot '${expr.slotName}', which is not declared.",
                            "Declare the slot in the slots { } block, or correct the slot name."
                        )
                    } else if (!isValidValue(slot.domain, expr.value)) {
                        violations += error(
                            ContractViolationCode.UNRESOLVED_REFERENCE,
                            "$where compares slot '${expr.slotName}' with '${expr.value}', " +
                                "which is not a value of the slot's domain.",
                            "Use a value from the declared domain of '${expr.slotName}'."
                        )
                    }
                }
                is NodeInSet -> for (nodeName in expr.nodeNames - nodes) {
                    violations += error(
                        ContractViolationCode.UNRESOLVED_REFERENCE,
                        "$where refers to node '$nodeName', which is not declared in the graph contract.",
                        "Declare the node in the graph { } block, or correct the node name."
                    )
                }
                is AndExpr -> { visit(expr.left, where); visit(expr.right, where) }
                is OrExpr -> { visit(expr.left, where); visit(expr.right, where) }
                is NotExpr -> visit(expr.expr, where)
            }
        }

        for ((name, decl) in contract.toolDeclarations) {
            decl.guard?.let { visit(it, "The guard of tool '$name'") }
        }
        for (edge in contract.graphContract.edges) {
            edge.guard?.let { visit(it, "The guard of edge '${edge.from}' → '${edge.to}'") }
        }
        for (property in contract.properties) {
            visit(property.expression, "Property '${property.name}'")
        }
    }

    /**
     * The abstract action alphabet of a contract: tool names, rejection labels of guarded tools,
     * and graph-edge action labels.
     */
    private fun contractActions(contract: FormalContract): Set<String> = buildSet {
        addAll(contract.toolDeclarations.keys)
        for (decl in contract.toolDeclarations.values) {
            val reject = decl.onRejected
            if (decl.guard != null && reject is EmitLabelAction) add(reject.label)
        }
        for (edge in contract.graphContract.edges) edge.action?.let { add(it) }
    }

    private fun isValidValue(domain: FormalDomain, value: String): Boolean = when (domain) {
        BoolDomain -> value == "true" || value == "false"
        is EnumDomain -> value in domain.symbols
        is FiniteSymbolDomain -> value in domain.symbols
        is IntRangeDomain -> value.toIntOrNull()?.let { it in domain.min..domain.max } == true
        UnboundedStringDomain -> true
    }

    /**
     * Checks the visibly pushdown discipline at the level the contract can express: every
     * abstract action must belong to exactly one of the call, return, and internal classes, so
     * that the action alone determines the stack operation.
     */
    private fun checkCallReturnPartition(
        contract: FormalContract,
        violations: MutableList<ContractViolation>,
        warnings: MutableList<ContractWarning>
    ) {
        val partition = contract.callReturnContract ?: return
        val actions = contractActions(contract)
        for (actionName in (actions - partition.allLabels).sorted()) {
            violations += error(
                ContractViolationCode.CALL_RETURN_LABEL_MISMATCH,
                "Action '$actionName' is not assigned to the call, return, or internal class, " +
                    "so the stack operation of a step with this action is not determined.",
                "Add '$actionName' to exactly one of call(...), ret(...), or internal(...)."
            )
        }
        val unused = (partition.allLabels - actions).sorted()
        if (unused.isNotEmpty()) {
            warnings += ContractWarning(
                "The call/return partition lists labels that are not actions of the contract: " +
                    unused.joinToString() + "."
            )
        }
    }

    private fun checkStackScoped(
        contract: FormalContract,
        violations: MutableList<ContractViolation>,
        warnings: MutableList<ContractWarning>
    ) {
        // Stack-scoped contracts must still have finite frame alphabets
        if (contract.stackContract == null) {
            violations += error(
                ContractViolationCode.MISSING_STACK_CONTRACT,
                "StackScoped contracts must declare a stackContract { } block.",
                "Add a stack { frameKind(...) } block to the formalContract { } builder."
            )
        }
        // Tools and prompt still need to be finite-abstracted for stack-scoped
        checkToolDeclarations(contract, violations, warnings)
        checkPromptPolicyRegular(contract, violations)
    }

    // -----------------------------------------------------------------------
    // CallReturn checks
    // -----------------------------------------------------------------------

    private fun checkCallReturn(
        contract: FormalContract,
        violations: MutableList<ContractViolation>,
        warnings: MutableList<ContractWarning>
    ) {
        // Must have both stack and call-return contracts
        if (contract.stackContract == null) {
            violations += error(
                ContractViolationCode.MISSING_STACK_CONTRACT,
                "CallReturn contracts must declare a stackContract { } block.",
                "Add a stack { frameKind(...) } block."
            )
        }
        if (contract.callReturnContract == null) {
            violations += error(
                ContractViolationCode.MISSING_CALL_RETURN_CONTRACT,
                "CallReturn contracts must declare a callReturn { } block with call/return/internal label partition.",
                "Add a callReturn { call(...); ret(...); internal(...) } block."
            )
        }
        checkCallReturnPartition(contract, violations, warnings)
        checkToolDeclarations(contract, violations, warnings)
        checkPromptPolicyRegular(contract, violations)
    }

    // -----------------------------------------------------------------------
    // TC checks (diagnostic, never Rejected)
    // -----------------------------------------------------------------------

    private fun checkTC(
        contract: FormalContract,
        violations: MutableList<ContractViolation>,
        @Suppress("UNUSED_PARAMETER") warnings: MutableList<ContractWarning>
    ) {
        // For TC contracts, identify the sources that caused TC classification
        // and emit informational violations so the developer understands what to change
        // if they ever want to downgrade to Regular.
        val ltm = contract.longTermMemoryPolicy
        if (ltm.retrieval == MemoryAccess.Automatic && ltm.allowPromptAugmentation) {
            violations += info(
                ContractViolationCode.LONG_TERM_MEMORY_AUTO_RETRIEVAL_FORBIDDEN,
                "LongTermMemory automatic retrieval augments the prompt with raw records — TC source.",
                "Disable automatic retrieval or abstract retrieved records to finite slots to qualify as Regular."
            )
        }
        if (ltm.ingestion == MemoryAccess.Automatic) {
            violations += info(
                ContractViolationCode.LONG_TERM_MEMORY_AUTO_INGESTION_FORBIDDEN,
                "LongTermMemory automatic ingestion persists unbounded conversation content — TC source.",
                "Disable automatic ingestion to qualify as Regular."
            )
        }
        val pp = contract.persistencePolicy
        if (pp.mode == PersistenceMode.FullCheckpointAllowed || pp.allowMessageHistoryInCheckpoint) {
            violations += info(
                ContractViolationCode.PERSISTENCE_FULL_CHECKPOINT_FORBIDDEN,
                "Full persistence checkpoint includes message history — TC source.",
                "Use PersistenceMode.AbstractStateOnly to qualify as Regular."
            )
        }
        val amp = contract.agentMemoryPolicy
        if (amp.mode == AgentMemoryMode.Unrestricted) {
            violations += info(
                ContractViolationCode.AGENT_MEMORY_UNRESTRICTED_MODE,
                "Unrestricted AgentMemory — TC source.",
                "Use AgentMemoryMode.Disabled or AgentMemoryMode.FiniteFactsOnly."
            )
        }
        for (slot in contract.slots) {
            if (!slot.domain.isFinite) {
                violations += info(
                    ContractViolationCode.SLOT_UNBOUNDED_DOMAIN,
                    "Slot '${slot.name}' has an unbounded domain — TC source.",
                    "Replace with a finite domain to qualify as Regular."
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // State-space estimation
    // -----------------------------------------------------------------------

    private fun computeRegularStateBound(contract: FormalContract): Long? {
        val nodeCount = contract.graphContract.nodes.size.toLong()
        var slotProduct = 1L
        for (slot in contract.slots) {
            val size = slot.domain.size ?: return null
            slotProduct = safeMul(slotProduct, size) ?: return null
        }
        return safeMul(nodeCount, slotProduct)
    }

    private fun safeMul(a: Long, b: Long): Long? {
        if (b == 0L) return 0L
        val result = a * b
        return if (result / b == a) result else null // overflow check
    }

    // -----------------------------------------------------------------------
    // Violation factory helpers
    // -----------------------------------------------------------------------

    private fun error(
        code: ContractViolationCode,
        message: String,
        repair: String? = null
    ): ContractViolation = ContractViolation(code, Severity.Error, message, repair)

    private fun info(
        code: ContractViolationCode,
        message: String,
        repair: String? = null
    ): ContractViolation = ContractViolation(code, Severity.Info, message, repair)
}
