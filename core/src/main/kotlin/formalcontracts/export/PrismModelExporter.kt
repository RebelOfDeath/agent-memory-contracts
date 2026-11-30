package formalcontracts.export

import formalcontracts.certificate.FormalCertificate
import formalcontracts.contract.ActionPredicate
import formalcontracts.contract.AndExpr
import formalcontracts.contract.EmitLabelAction
import formalcontracts.contract.FormalToolDeclaration
import formalcontracts.contract.GraphEdge
import formalcontracts.contract.FormalContract
import formalcontracts.contract.NodeInSet
import formalcontracts.contract.NotExpr
import formalcontracts.contract.OrExpr
import formalcontracts.contract.PropertyContract
import formalcontracts.contract.PropertyExpression
import formalcontracts.contract.PropertyType
import formalcontracts.contract.SlotEquals
import formalcontracts.contract.ThrowExceptionAction
import formalcontracts.contract.ToolOutcome
import formalcontracts.model.BoolDomain
import formalcontracts.model.BoolValue
import formalcontracts.model.EnumDomain
import formalcontracts.model.FiniteSymbolDomain
import formalcontracts.model.FormalSlot
import formalcontracts.model.IntRangeDomain
import formalcontracts.model.IntValue
import formalcontracts.model.MemoryClass
import formalcontracts.model.SymbolValue
import formalcontracts.model.UnboundedStringDomain

/**
 * Exports a [FormalContract] to PRISM model checker format.
 *
 * ### What is generated
 *
 * **`.prism` file**: an MDP with one module containing
 * - an integer variable `node` encoding the control-flow graph node,
 * - integer/bool variables for every declared formal slot,
 * - an integer variable `last_action` (only when properties or guards use action predicates),
 * - one command per declared graph edge,
 * - one command per [ToolOutcome] of every tool, restricted to the tool's allowed nodes,
 * - one rejection command per guarded tool with an `EmitLabel` rejection action,
 * - an absorbing self-loop on terminal nodes,
 * - `formula node_terminal` for the set of terminal nodes,
 * - `label` declarations for every [PropertyContract].
 *
 * **`.props` file**: one `Pmax=? [ F "name" ];` query per property.
 *
 * ### Concrete vs. skeleton transitions
 *
 * | Condition | Generated transition |
 * |---|---|
 * | Tool has outcomes with slot updates or nextNode | `(slot'=V) & (node'=X)` |
 * | Tool has name-only outcomes (no updates) | One `(last_action'=k)` command per outcome |
 * | Tool has no outcomes at all | One `(last_action'=k)` command |
 * | Graph edges declared | `(node'=X)` edge commands |
 * | No graph edges | No internal navigation commands |
 *
 * ### Nondeterminism and probabilities
 *
 * The contract carries no transition probabilities. Every generated command has a single update
 * with probability 1, and all choices (which tool is attempted, which outcome occurs) are
 * nondeterministic alternatives resolved by the MDP scheduler. The model is therefore a sound
 * over-approximation of any closed loop whose steps are represented in the contract: `Pmax`
 * values are 0 or 1 and decide whether a labeled region is reachable.
 *
 * ### Usage
 * ```kotlin
 * val exporter = PrismModelExporter()
 * val modelText = exporter.exportModel(contract, certificate)
 * val propsText = exporter.exportProperties(contract)
 * ```
 */
public class PrismModelExporter {

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Generates the content of a `.prism` model file from the given contract.
     *
     * @param contract    The formal contract to export.
     * @param certificate Optional certificate from [FormalConformanceChecker]; the state-space
     *                    bound is embedded in the header comment when present.
     * @return PRISM model text ready to be written to a `.prism` file.
     */
    public fun exportModel(
        contract: FormalContract,
        certificate: FormalCertificate? = null
    ): String {
        val sb = StringBuilder()

        val nodeOrder   = buildNodeOrder(contract)
        val nodeIndex   = nodeOrder.withIndex().associate { (i, n) -> n to i }
        val actionNames = buildActionNames(contract)
        val actionIndex = actionNames.withIndex().associate { (i, a) -> a to (i + 1) }
        val needsLastAction = anyActionPredicate(contract)

        appendFileHeader(sb, contract, certificate, nodeOrder, actionNames, needsLastAction)

        when (contract.memoryClass) {
            MemoryClass.TC -> {
                sb.appendLine("// WARNING: TC contracts cannot be exported as a finite PRISM model.")
                sb.appendLine("// The skeleton below is for structural reference only.")
                sb.appendLine()
            }
            MemoryClass.StackScoped, MemoryClass.CallReturn -> {
                sb.appendLine("// NOTE: ${contract.memoryClass} contracts map to pushdown systems.")
                sb.appendLine("// The MDP below encodes only the finite-slot layer; stack depth is abstracted away.")
                sb.appendLine()
            }
            else -> Unit
        }

        sb.appendLine("mdp")
        sb.appendLine()

        val moduleName = sanitizeId(contract.id)
        sb.appendLine("module $moduleName")
        sb.appendLine()

        appendNodeVariable(sb, nodeOrder)
        if (needsLastAction) appendLastActionVariable(sb, actionNames)

        if (contract.slots.isNotEmpty()) {
            sb.appendLine("  // Formal slots")
            contract.slots.forEach { appendSlotVariable(sb, it) }
            sb.appendLine()
        }

        // Graph edge transitions
        if (contract.graphContract.edges.isNotEmpty()) {
            sb.appendLine("  // === Graph edge transitions (internal navigation) ===")
            sb.appendLine()
            contract.graphContract.edges.forEach { edge ->
                appendEdgeTransition(sb, edge, contract, nodeIndex, actionIndex, needsLastAction)
            }
        }

        // Tool transitions
        contract.toolDeclarations.values
            .sortedBy { it.name }
            .forEach { tool ->
                appendToolTransitions(sb, tool, contract, nodeIndex, actionIndex, needsLastAction)
            }

        val terminalIds = contract.graphContract.terminalNodes
            .mapNotNull { nodeIndex[it] }
            .sorted()
        if (terminalIds.isNotEmpty()) {
            sb.appendLine("  // Terminal nodes are absorbing")
            sb.appendLine("  [] node_terminal -> true;")
            sb.appendLine()
        }

        sb.appendLine("endmodule")
        sb.appendLine()

        sb.appendLine("// Terminal-state predicate (referenced in transition guards above)")
        val terminalPredicate =
            if (terminalIds.isEmpty()) "false" else terminalIds.joinToString(" | ") { "node=$it" }
        sb.appendLine("formula node_terminal = $terminalPredicate;")
        sb.appendLine()

        if (contract.properties.isNotEmpty()) {
            sb.appendLine("// === Property Labels ===")
            sb.appendLine()
            contract.properties.forEach { prop ->
                appendPropertyLabel(sb, prop, contract, nodeIndex, actionIndex)
            }
        }

        return sb.toString()
    }

    /**
     * Generates the content of a `.props` properties file from the given contract.
     *
     * @param contract The formal contract to export.
     * @return PRISM property query text ready to be written to a `.props` file.
     */
    public fun exportProperties(contract: FormalContract): String {
        val sb = StringBuilder()
        sb.appendLine("// PRISM property queries for contract \"${contract.id}\"")
        sb.appendLine("// Memory class: ${contract.memoryClass}")
        sb.appendLine()

        contract.properties.forEach { prop ->
            when (prop.type) {
                PropertyType.Safety -> {
                    sb.appendLine("// Safety: \"${prop.name}\" must never be reached.")
                    sb.appendLine("// For a correctly guarded implementation the answer should be 0.")
                    sb.appendLine("Pmax=? [ F \"${prop.name}\" ];")
                }
                PropertyType.Reachability -> {
                    sb.appendLine("// Reachability: can a state satisfying \"${prop.name}\" be reached?")
                    sb.appendLine("Pmax=? [ F \"${prop.name}\" ];")
                }
            }
            sb.appendLine()
        }

        return sb.toString()
    }

    // -------------------------------------------------------------------------
    // File header
    // -------------------------------------------------------------------------

    private fun appendFileHeader(
        sb: StringBuilder,
        contract: FormalContract,
        certificate: FormalCertificate?,
        nodeOrder: List<String>,
        actionNames: List<String>,
        needsLastAction: Boolean
    ) {
        val hasEdges   = contract.graphContract.edges.isNotEmpty()
        val hasEffects = contract.toolDeclarations.values.any { tool ->
            tool.outcomes.any { it.slotUpdates.isNotEmpty() || it.nextNode != null }
        }
        val modelKind = when {
            hasEdges || hasEffects -> "concrete MDP"
            else -> "guard/action skeleton MDP (add graph edges and tool-outcome effects for concrete transitions)"
        }
        sb.appendLine("// PRISM MDP model generated from FormalContract \"${contract.id}\"")
        sb.appendLine("// Memory class : ${contract.memoryClass}")
        sb.appendLine("// Model kind   : $modelKind")
        if (certificate?.stateSpaceBound != null) {
            sb.appendLine("// State-space bound : ${certificate.stateSpaceBound} abstract states")
        }
        sb.appendLine("// All choices are nondeterministic; every command has probability 1.")
        sb.appendLine("// Generated by agent-memory-contracts")
        sb.appendLine("//")
        sb.appendLine("// Node encoding:")
        nodeOrder.forEachIndexed { i, node ->
            val tags = buildList {
                if (node == contract.graphContract.initialNode) add("initial")
                if (node in contract.graphContract.terminalNodes) add("terminal")
            }
            val tagStr = if (tags.isEmpty()) "" else "  [${tags.joinToString(", ")}]"
            sb.appendLine("//   $i = $node$tagStr")
        }
        if (needsLastAction && actionNames.isNotEmpty()) {
            sb.appendLine("//")
            sb.appendLine("// Last-action encoding (last_action variable):")
            sb.appendLine("//   0 = none")
            actionNames.forEachIndexed { i, name ->
                sb.appendLine("//   ${i + 1} = $name")
            }
        }
        val enumSlots = contract.slots.filter {
            it.domain is EnumDomain || it.domain is FiniteSymbolDomain
        }
        if (enumSlots.isNotEmpty()) {
            sb.appendLine("//")
            sb.appendLine("// Slot value encodings (integer index → symbol name):")
            enumSlots.forEach { slot ->
                val symbols: List<String> = when (val d = slot.domain) {
                    is EnumDomain         -> d.symbols
                    is FiniteSymbolDomain -> d.symbols.sorted()
                    else                  -> emptyList()
                }
                sb.appendLine("//   ${slot.name}: ${symbols.mapIndexed { i, s -> "$i=$s" }.joinToString(", ")}")
            }
        }
        sb.appendLine()
    }

    // -------------------------------------------------------------------------
    // Module variable declarations
    // -------------------------------------------------------------------------

    private fun appendNodeVariable(sb: StringBuilder, nodeOrder: List<String>) {
        sb.appendLine("  // Control-flow node (see header comment for encoding)")
        sb.appendLine("  node : [0..${nodeOrder.size - 1}] init 0;")
        sb.appendLine()
    }

    private fun appendLastActionVariable(sb: StringBuilder, actionNames: List<String>) {
        sb.appendLine("  // Last emitted action — 0 = none (see header comment for encoding)")
        sb.appendLine("  last_action : [0..${actionNames.size}] init 0;")
        sb.appendLine()
    }

    private fun appendSlotVariable(sb: StringBuilder, slot: FormalSlot) {
        when (val domain = slot.domain) {
            BoolDomain -> {
                val init = (slot.initial as? BoolValue)?.value ?: false
                sb.appendLine("  ${slot.name} : bool init $init;")
            }
            is EnumDomain -> {
                val initIdx = symbolIndex(domain.symbols, (slot.initial as? SymbolValue)?.name) ?: 0
                sb.appendLine("  ${slot.name} : [0..${domain.symbols.size - 1}] init $initIdx;")
            }
            is FiniteSymbolDomain -> {
                val sorted = domain.symbols.sorted()
                val initIdx = symbolIndex(sorted, (slot.initial as? SymbolValue)?.name) ?: 0
                sb.appendLine("  ${slot.name} : [0..${sorted.size - 1}] init $initIdx;")
            }
            is IntRangeDomain -> {
                val initVal = (slot.initial as? IntValue)?.value ?: domain.min
                sb.appendLine("  ${slot.name} : [${domain.min}..${domain.max}] init $initVal;")
            }
            UnboundedStringDomain -> {
                sb.appendLine("  // WARNING: slot '${slot.name}' uses UnboundedStringDomain — cannot be encoded in PRISM")
            }
        }
    }

    // -------------------------------------------------------------------------
    // Graph edge transitions
    // -------------------------------------------------------------------------

    private fun appendEdgeTransition(
        sb: StringBuilder,
        edge: GraphEdge,
        contract: FormalContract,
        nodeIndex: Map<String, Int>,
        actionIndex: Map<String, Int>,
        needsLastAction: Boolean
    ) {
        val fromId = nodeIndex[edge.from] ?: return
        val toId   = nodeIndex[edge.to]   ?: return

        val guardParts = mutableListOf("node=$fromId", "!node_terminal")
        if (edge.guard != null) {
            guardParts += "(${exprToPrism(edge.guard, contract, nodeIndex, actionIndex)})"
        }
        val guardStr    = guardParts.joinToString(" & ")
        val actionLabel = if (edge.action != null) "[${edge.action}]" else "[]"
        val guardInfo   = if (edge.guard != null) " [guarded]" else ""
        val updates = mutableListOf("(node'=$toId)")
        val actionIdx = edge.action?.let { actionIndex[it] }
        if (needsLastAction && actionIdx != null) updates += "(last_action'=$actionIdx)"

        sb.appendLine("  // Edge: ${edge.from} → ${edge.to}$guardInfo")
        sb.appendLine("  $actionLabel $guardStr -> ${updates.joinToString(" & ")};")
        sb.appendLine()
    }

    // -------------------------------------------------------------------------
    // Tool transitions
    // -------------------------------------------------------------------------

    private fun appendToolTransitions(
        sb: StringBuilder,
        tool: FormalToolDeclaration,
        contract: FormalContract,
        nodeIndex: Map<String, Int>,
        actionIndex: Map<String, Int>,
        needsLastAction: Boolean
    ) {
        val actionIdx  = actionIndex[tool.name]
        val guardPrism = tool.guard?.let { exprToPrism(it, contract, nodeIndex, actionIndex) }

        // Where the tool may be attempted: the declared nodes, or any non-terminal node.
        val locationParts = buildList {
            val ids = tool.allowedNodes.mapNotNull { nodeIndex[it] }.sorted()
            when (ids.size) {
                0 -> Unit
                1 -> add("node=${ids.single()}")
                else -> add("(${ids.joinToString(" | ") { "node=$it" }})")
            }
            add("!node_terminal")
        }
        val location = locationParts.joinToString(" & ")
        val enabledGuard = if (guardPrism != null) "$location & ($guardPrism)" else location

        sb.appendLine("  // Tool: ${tool.name}  effect=${tool.effect}")

        if (tool.outcomes.isEmpty()) {
            // Skeleton: no outcomes declared, so the command only records the action.
            val update = if (needsLastAction && actionIdx != null) "(last_action'=$actionIdx)" else "true"
            sb.appendLine("  // No outcomes declared: the command records the action only.")
            sb.appendLine("  [${tool.name}] $enabledGuard -> $update;")
        } else {
            // One nondeterministic command per declared outcome.
            for (outcome in tool.outcomes) {
                val updates = buildOutcomeUpdate(outcome, actionIdx, needsLastAction, nodeIndex, contract)
                sb.appendLine("  // Outcome: ${outcome.name}")
                sb.appendLine("  [${tool.name}] $enabledGuard -> $updates;")
            }
        }
        sb.appendLine()

        // Rejection transition: only a guarded tool can be rejected by the tool gate.
        if (guardPrism == null) return
        when (val reject = tool.onRejected) {
            is EmitLabelAction -> {
                val rejectIdx    = actionIndex[reject.label]
                val rejectGuard  = "$location & !($guardPrism)"
                val updates = buildList {
                    reject.nextNode?.let { target -> nodeIndex[target]?.let { add("(node'=$it)") } }
                    if (needsLastAction && rejectIdx != null) add("(last_action'=$rejectIdx)")
                }
                val rejectUpdate = if (updates.isEmpty()) "true" else updates.joinToString(" & ")
                sb.appendLine("  // Rejection: ${tool.name} attempted while its guard is false → `${reject.label}`")
                sb.appendLine("  [${reject.label}] $rejectGuard -> $rejectUpdate;")
                sb.appendLine()
            }
            ThrowExceptionAction -> {
                sb.appendLine("  // Rejection: ${tool.name} attempted while its guard is false → error (no transition)")
                sb.appendLine()
            }
        }
    }

    /**
     * Builds the PRISM update string for one [ToolOutcome].
     *
     * The update is: `(slot1'=v1) & (slot2'=v2) & (node'=X) & (last_action'=k)`.
     * If every part is absent, the update is `true` (no variable changes).
     */
    private fun buildOutcomeUpdate(
        outcome: ToolOutcome,
        actionIdx: Int?,
        needsLastAction: Boolean,
        nodeIndex: Map<String, Int>,
        contract: FormalContract
    ): String {
        val parts = mutableListOf<String>()

        for ((slotName, value) in outcome.slotUpdates) {
            val assign = slotAssignToPrism(slotName, value, contract)
            if (assign != null) parts += assign
        }

        if (outcome.nextNode != null) {
            val nodeId = nodeIndex[outcome.nextNode]
            if (nodeId != null) parts += "(node'=$nodeId)"
        }

        if (needsLastAction && actionIdx != null) {
            parts += "(last_action'=$actionIdx)"
        }

        return if (parts.isEmpty()) "true" else parts.joinToString(" & ")
    }

    // -------------------------------------------------------------------------
    // Property labels
    // -------------------------------------------------------------------------

    private fun appendPropertyLabel(
        sb: StringBuilder,
        prop: PropertyContract,
        contract: FormalContract,
        nodeIndex: Map<String, Int>,
        actionIndex: Map<String, Int>
    ) {
        sb.appendLine("// ${prop.type.name} property: ${prop.name}")
        val prismExpr = exprToPrism(prop.expression, contract, nodeIndex, actionIndex)
        sb.appendLine("label \"${prop.name}\" = $prismExpr;")
        sb.appendLine()
    }

    // -------------------------------------------------------------------------
    // Expression → PRISM predicate string
    // -------------------------------------------------------------------------

    private fun exprToPrism(
        expr: PropertyExpression,
        contract: FormalContract,
        nodeIndex: Map<String, Int>,
        actionIndex: Map<String, Int>
    ): String = when (expr) {
        is ActionPredicate -> {
            val idx = actionIndex[expr.actionName]
            if (idx != null) "last_action=$idx"
            else "false /* unknown action: ${expr.actionName} */"
        }
        is SlotEquals -> slotEqToPrism(expr, contract)
        is NodeInSet  -> {
            val parts = expr.nodeNames.mapNotNull { nodeIndex[it] }.sorted()
            if (parts.isEmpty()) "false /* no matching nodes */"
            else parts.joinToString(" | ") { "node=$it" }
        }
        is AndExpr -> {
            val l = exprToPrism(expr.left,  contract, nodeIndex, actionIndex)
            val r = exprToPrism(expr.right, contract, nodeIndex, actionIndex)
            "($l) & ($r)"
        }
        is OrExpr  -> {
            val l = exprToPrism(expr.left,  contract, nodeIndex, actionIndex)
            val r = exprToPrism(expr.right, contract, nodeIndex, actionIndex)
            "($l) | ($r)"
        }
        is NotExpr -> "!(${exprToPrism(expr.expr, contract, nodeIndex, actionIndex)})"
    }

    /** Translates a [SlotEquals] predicate to a PRISM boolean expression. */
    private fun slotEqToPrism(expr: SlotEquals, contract: FormalContract): String {
        val slot = contract.slot(expr.slotName)
            ?: return "false /* unknown slot: ${expr.slotName} */"
        return when (val domain = slot.domain) {
            BoolDomain            -> "${slot.name}=${expr.value}"
            is EnumDomain         -> {
                val idx = domain.symbols.indexOf(expr.value)
                if (idx >= 0) "${slot.name}=$idx"
                else "false /* unknown enum value \"${expr.value}\" in ${domain.symbols} */"
            }
            is FiniteSymbolDomain -> {
                val sorted = domain.symbols.sorted()
                val idx = sorted.indexOf(expr.value)
                if (idx >= 0) "${slot.name}=$idx"
                else "false /* unknown symbol \"${expr.value}\" */"
            }
            is IntRangeDomain     -> "${slot.name}=${expr.value}"
            UnboundedStringDomain -> "false /* unbounded slot: ${slot.name} */"
        }
    }

    /**
     * Translates a slot update (name → domain-value string) to a PRISM assignment `(slot'=V)`.
     * Returns null if the slot or value cannot be resolved (the update is silently skipped).
     */
    private fun slotAssignToPrism(
        slotName: String,
        value: String,
        contract: FormalContract
    ): String? {
        val slot = contract.slot(slotName) ?: return null
        return when (val domain = slot.domain) {
            BoolDomain            -> "($slotName'=$value)"
            is EnumDomain         -> {
                val idx = domain.symbols.indexOf(value)
                if (idx >= 0) "($slotName'=$idx)" else null
            }
            is FiniteSymbolDomain -> {
                val sorted = domain.symbols.sorted()
                val idx = sorted.indexOf(value)
                if (idx >= 0) "($slotName'=$idx)" else null
            }
            is IntRangeDomain     -> "($slotName'=$value)"
            UnboundedStringDomain -> null
        }
    }

    // -------------------------------------------------------------------------
    // Ordering / naming utilities
    // -------------------------------------------------------------------------

    /**
     * Deterministic node ordering: initial node first, then non-terminal non-initial nodes
     * sorted alphabetically, then terminal nodes sorted alphabetically.
     */
    private fun buildNodeOrder(contract: FormalContract): List<String> {
        val graph      = contract.graphContract
        val nonInitial = (graph.nodes - setOf(graph.initialNode) - graph.terminalNodes).sorted()
        val terminals  = graph.terminalNodes.sorted()
        return listOf(graph.initialNode) + nonInitial + terminals
    }

    /**
     * All action names used in transitions: tool names (sorted), then [EmitLabelAction]
     * rejection labels of guarded tools, then graph-edge action labels (each group sorted,
     * without repetitions).
     */
    private fun buildActionNames(contract: FormalContract): List<String> {
        val toolNames = contract.toolDeclarations.keys.sorted()
        val rejectLabels = contract.toolDeclarations.values
            .filter { it.guard != null }
            .mapNotNull { (it.onRejected as? EmitLabelAction)?.label }
            .filter { it !in toolNames }
            .distinct()
            .sorted()
        val edgeActions = contract.graphContract.edges
            .mapNotNull { it.action }
            .filter { it !in toolNames && it !in rejectLabels }
            .distinct()
            .sorted()
        return toolNames + rejectLabels + edgeActions
    }

    /** Returns true if any property expression or tool guard references an [ActionPredicate]. */
    private fun anyActionPredicate(contract: FormalContract): Boolean =
        contract.properties.any { hasActionPredicate(it.expression) } ||
        contract.toolDeclarations.values.any { tool ->
            tool.guard?.let { hasActionPredicate(it) } == true
        }

    private fun hasActionPredicate(expr: PropertyExpression): Boolean = when (expr) {
        is ActionPredicate          -> true
        is SlotEquals, is NodeInSet -> false
        is AndExpr -> hasActionPredicate(expr.left) || hasActionPredicate(expr.right)
        is OrExpr  -> hasActionPredicate(expr.left) || hasActionPredicate(expr.right)
        is NotExpr -> hasActionPredicate(expr.expr)
    }

    private fun symbolIndex(symbols: List<String>, name: String?): Int? =
        name?.let { symbols.indexOf(it).takeIf { idx -> idx >= 0 } }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_]"), "_")
}
