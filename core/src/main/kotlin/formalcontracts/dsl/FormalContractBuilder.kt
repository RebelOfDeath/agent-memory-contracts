package formalcontracts.dsl

import formalcontracts.contract.CallReturnContract
import formalcontracts.contract.EmitLabelAction
import formalcontracts.contract.FormalToolDeclaration
import formalcontracts.contract.GraphContract
import formalcontracts.contract.GraphEdge
import formalcontracts.contract.FormalContract
import formalcontracts.contract.PropertyContract
import formalcontracts.contract.PropertyExpression
import formalcontracts.contract.PropertyType
import formalcontracts.contract.RejectionAction
import formalcontracts.contract.StackContract
import formalcontracts.contract.ToolEffect
import formalcontracts.contract.ToolOutcome
import formalcontracts.model.BoolDomain
import formalcontracts.model.EnumDomain
import formalcontracts.model.FormalDomain
import formalcontracts.model.FormalSlot
import formalcontracts.model.FormalValue
import formalcontracts.model.MemoryClass
import formalcontracts.policy.AgentMemoryMode
import formalcontracts.policy.AgentMemoryPolicy
import formalcontracts.policy.LongTermMemoryPolicy
import formalcontracts.policy.MemoryAccess
import formalcontracts.policy.PersistencePolicy
import formalcontracts.policy.PersistenceMode
import formalcontracts.policy.PromptMode
import formalcontracts.policy.PromptPolicy
import formalcontracts.policy.PromptSource

// ---------------------------------------------------------------------------
// Entry point
// ---------------------------------------------------------------------------

/**
 * Creates a [FormalContract] using a type-safe builder DSL.
 *
 * Example:
 * ```kotlin
 * val bookingContract = formalContract("flight-booking") {
 *     memoryClass = MemoryClass.Regular
 *
 *     slots {
 *         bool("destKnown")
 *         enum("budget", listOf("missing", "under", "over"), initial = "missing")
 *     }
 *
 *     prompt { mode = PromptMode.ContractOnly }
 *     persistence { mode = PersistenceMode.Disabled }
 *     agentMemory { mode = AgentMemoryMode.Disabled }
 *     longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
 *
 *     tools {
 *         tool("bookFlight", ToolEffect.IrreversibleExternal) {
 *             enabledWhen { slotEq("quote", "under") and slotEq("confirmed", "true") }
 *             outcomes("booked")
 *         }
 *     }
 *
 *     graph {
 *         node("GetDest"); node("Search"); node("Confirm"); node("Booked")
 *         initial("GetDest")
 *         terminal("Booked")
 *     }
 *
 *     properties {
 *         safety("actual_bad") {
 *             action("bookFlight") and not(slotEq("confirmed", "true"))
 *         }
 *     }
 * }
 * ```
 */
public fun formalContract(
    id: String,
    block: FormalContractBuilder.() -> Unit
): FormalContract = FormalContractBuilder(id).apply(block).build()

// ---------------------------------------------------------------------------
// Top-level builder
// ---------------------------------------------------------------------------

@DslMarker
public annotation class FormalContractDsl

/**
 * Builder for [FormalContract]. Use [formalContract] to obtain an instance.
 */
@FormalContractDsl
public class FormalContractBuilder(private val id: String) {

    /** Claimed memory classification for this contract. */
    public var memoryClass: MemoryClass = MemoryClass.Regular

    private val slots = mutableListOf<FormalSlot>()
    private var promptPolicy = PromptPolicy.Regular
    private var persistencePolicy = PersistencePolicy.Disabled
    private var agentMemoryPolicy = AgentMemoryPolicy.Disabled
    private var longTermMemoryPolicy = LongTermMemoryPolicy.Disabled
    private val toolDeclarations = mutableMapOf<String, FormalToolDeclaration>()
    private var graphContract: GraphContract? = null
    private var stackContract: StackContract? = null
    private var callReturnContract: CallReturnContract? = null
    private val properties = mutableListOf<PropertyContract>()

    /** Declares the finite memory slots for this contract. */
    public fun slots(block: SlotsBuilder.() -> Unit) {
        slots += SlotsBuilder().apply(block).build()
    }

    /** Configures the prompt policy. */
    public fun prompt(block: PromptPolicyBuilder.() -> Unit) {
        promptPolicy = PromptPolicyBuilder(promptPolicy).apply(block).build()
    }

    /** Configures the persistence policy. */
    public fun persistence(block: PersistencePolicyBuilder.() -> Unit) {
        persistencePolicy = PersistencePolicyBuilder(persistencePolicy).apply(block).build()
    }

    /** Configures the AgentMemory policy. */
    public fun agentMemory(block: AgentMemoryPolicyBuilder.() -> Unit) {
        agentMemoryPolicy = AgentMemoryPolicyBuilder(agentMemoryPolicy).apply(block).build()
    }

    /** Configures the LongTermMemory policy. */
    public fun longTermMemory(block: LongTermMemoryPolicyBuilder.() -> Unit) {
        longTermMemoryPolicy = LongTermMemoryPolicyBuilder(longTermMemoryPolicy).apply(block).build()
    }

    /** Declares the tool contracts for all tools available to the agent. */
    public fun tools(block: ToolsBuilder.() -> Unit) {
        val builder = ToolsBuilder()
        builder.apply(block)
        toolDeclarations += builder.build()
    }

    /** Declares the finite control-flow graph. */
    public fun graph(block: GraphContractBuilder.() -> Unit) {
        graphContract = GraphContractBuilder().apply(block).build()
    }

    /** Declares the stack structure for StackScoped and CallReturn contracts. */
    public fun stack(block: StackContractBuilder.() -> Unit) {
        stackContract = StackContractBuilder().apply(block).build()
    }

    /** Declares the call/return label partition for CallReturn contracts. */
    public fun callReturn(block: CallReturnContractBuilder.() -> Unit) {
        callReturnContract = CallReturnContractBuilder().apply(block).build()
    }

    /** Declares temporal properties to verify against the contract. */
    public fun properties(block: PropertiesBuilder.() -> Unit) {
        properties += PropertiesBuilder().apply(block).build()
    }

    /** Builds the [FormalContract]. Throws if required fields are missing. */
    public fun build(): FormalContract {
        val graph = requireNotNull(graphContract) {
            "formalContract '$id': graph { } block is required"
        }
        return FormalContract(
            id = id,
            memoryClass = memoryClass,
            slots = slots.toList(),
            promptPolicy = promptPolicy,
            persistencePolicy = persistencePolicy,
            agentMemoryPolicy = agentMemoryPolicy,
            longTermMemoryPolicy = longTermMemoryPolicy,
            toolDeclarations = toolDeclarations.toMap(),
            graphContract = graph,
            stackContract = stackContract,
            callReturnContract = callReturnContract,
            properties = properties.toList()
        )
    }
}

// ---------------------------------------------------------------------------
// Slots builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class SlotsBuilder {
    private val slots = mutableListOf<FormalSlot>()

    /** Declares a boolean slot (domain = {false, true}). */
    public fun bool(name: String, initial: Boolean? = null): FormalSlot {
        val slot = FormalSlot(
            name = name,
            domain = BoolDomain,
            initial = initial?.let { formalcontracts.model.BoolValue(it) }
        )
        slots += slot
        return slot
    }

    /** Declares a slot with a finite enumerated domain. */
    public fun enum(
        name: String,
        symbols: List<String>,
        initial: String? = null
    ): FormalSlot {
        val slot = FormalSlot(
            name = name,
            domain = EnumDomain(symbols),
            initial = initial?.let { formalcontracts.model.SymbolValue(it) }
        )
        slots += slot
        return slot
    }

    /** Declares a slot with a custom [FormalDomain]. */
    public fun slot(name: String, domain: FormalDomain, initial: FormalValue? = null): FormalSlot {
        val s = FormalSlot(name, domain, initial)
        slots += s
        return s
    }

    internal fun build(): List<FormalSlot> = slots.toList()
}

// ---------------------------------------------------------------------------
// Prompt policy builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class PromptPolicyBuilder(private var current: PromptPolicy) {
    public var mode: PromptMode
        get() = current.mode
        set(v) { current = current.copy(mode = v) }

    public var allowSystemPrompt: Boolean
        get() = current.allowSystemPrompt
        set(v) { current = current.copy(allowSystemPrompt = v) }

    public var allowRawToolResults: Boolean
        get() = current.allowRawToolResults
        set(v) { current = current.copy(allowRawToolResults = v) }

    public var allowRawToolTranscripts: Boolean
        get() = current.allowRawToolTranscripts
        set(v) { current = current.copy(allowRawToolTranscripts = v) }

    public var allowHistoryCompression: Boolean
        get() = current.allowHistoryCompression
        set(v) { current = current.copy(allowHistoryCompression = v) }

    /** Declares the slot names whose values may appear in the LLM prompt. */
    public fun includeSlots(vararg names: String) {
        current = current.copy(includedSlots = current.includedSlots + names.toSet())
    }

    /** Forbids the given prompt source from contributing to the prompt. */
    public fun forbid(source: PromptSource) {
        current = current.copy(forbiddenSources = current.forbiddenSources + source)
    }

    /** Forbids all sources that may introduce unbounded content. */
    public fun forbidAllUnbounded() {
        current = current.copy(forbiddenSources = PromptSource.allUnbounded())
    }

    /** Allows last N messages (e.g. for LastNMessages mode). */
    public fun allowLastN(n: Int) {
        current = current.copy(allowLastNMessages = n, mode = PromptMode.LastNMessages)
    }

    internal fun build(): PromptPolicy = current
}

// ---------------------------------------------------------------------------
// Persistence policy builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class PersistencePolicyBuilder(private var current: PersistencePolicy) {
    public var mode: PersistenceMode
        get() = current.mode
        set(v) { current = current.copy(mode = v) }

    public var allowMessageHistoryInCheckpoint: Boolean
        get() = current.allowMessageHistoryInCheckpoint
        set(v) { current = current.copy(allowMessageHistoryInCheckpoint = v) }

    internal fun build(): PersistencePolicy = current
}

// ---------------------------------------------------------------------------
// AgentMemory policy builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class AgentMemoryPolicyBuilder(private var current: AgentMemoryPolicy) {
    public var mode: AgentMemoryMode
        get() = current.mode
        set(v) { current = current.copy(mode = v) }

    public var allowLoadAll: Boolean
        get() = current.allowLoadAll
        set(v) { current = current.copy(allowLoadAll = v) }

    public var allowAutoDetectFacts: Boolean
        get() = current.allowAutoDetectFacts
        set(v) { current = current.copy(allowAutoDetectFacts = v) }

    /** Declares a finite fact domain (for FiniteFactsOnly mode). */
    public fun finiteFact(name: String, domain: FormalDomain) {
        current = current.copy(finiteFacts = current.finiteFacts + (name to domain))
    }

    internal fun build(): AgentMemoryPolicy = current
}

// ---------------------------------------------------------------------------
// LongTermMemory policy builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class LongTermMemoryPolicyBuilder(private var current: LongTermMemoryPolicy) {
    public var retrieval: MemoryAccess
        get() = current.retrieval
        set(v) { current = current.copy(retrieval = v) }

    public var ingestion: MemoryAccess
        get() = current.ingestion
        set(v) { current = current.copy(ingestion = v) }

    public var allowPromptAugmentation: Boolean
        get() = current.allowPromptAugmentation
        set(v) { current = current.copy(allowPromptAugmentation = v) }

    public var maxRetrievedRecords: Int?
        get() = current.maxRetrievedRecords
        set(v) { current = current.copy(maxRetrievedRecords = v) }

    internal fun build(): LongTermMemoryPolicy = current
}

// ---------------------------------------------------------------------------
// Tools builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class ToolsBuilder {
    private val declarations = mutableMapOf<String, FormalToolDeclaration>()

    /**
     * Declares a tool contract.
     *
     * @param name Tool name as registered in the ToolRegistry.
     * @param effect External side-effect class.
     * @param block Additional configuration (guard, outcomes, rejection action).
     */
    public fun tool(
        name: String,
        effect: ToolEffect,
        block: ToolDeclarationBuilder.() -> Unit = {}
    ): FormalToolDeclaration {
        val decl = ToolDeclarationBuilder(name, effect).apply(block).build()
        declarations[name] = decl
        return decl
    }

    internal fun build(): Map<String, FormalToolDeclaration> = declarations.toMap()
}

@FormalContractDsl
public class ToolDeclarationBuilder(private val name: String, private val effect: ToolEffect) {
    private var guard: PropertyExpression? = null
    private val outcomes = mutableListOf<ToolOutcome>()
    private var onRejected: RejectionAction = EmitLabelAction("reject_invalid")
    private val argsDomains = mutableMapOf<String, FormalDomain>()
    private val resultDomains = mutableMapOf<String, FormalDomain>()
    private val allowedNodes = mutableSetOf<String>()

    /**
     * Restricts the tool to the given graph nodes. Without this call the tool may be attempted
     * at every non-terminal node.
     */
    public fun at(vararg nodes: String) {
        allowedNodes += nodes
    }

    /** Sets the guard predicate. The tool is enabled only when this expression is true. */
    public fun enabledWhen(block: () -> PropertyExpression) {
        guard = block()
    }

    /**
     * Declares name-only outcomes (no slot updates, no node transition).
     * Use this shorthand when the tool result does not update any abstract slot directly.
     * For outcomes that update slots or change the current node use [outcome] instead.
     */
    public fun outcomes(vararg names: String) {
        outcomes += names.map { ToolOutcome(it) }
    }

    /**
     * Declares a single outcome with optional slot updates and a target node.
     *
     * ```kotlin
     * outcome("underBudget") {
     *     update("quote", "under")   // sets slot 'quote' to "under" on this outcome
     * }
     * outcome("booked") {
     *     update("confirmed", "true")
     *     nextNode("Booked")         // transitions to the "Booked" graph node
     * }
     * outcome("failure")             // name-only, no updates
     * ```
     */
    public fun outcome(name: String, block: ToolOutcomeBuilder.() -> Unit = {}) {
        outcomes += ToolOutcomeBuilder(name).apply(block).build()
    }

    /** Configures what happens when the guard is false (default: emit "reject_invalid"). */
    public fun onRejected(action: RejectionAction) {
        onRejected = action
    }

    /** Declares a finite domain for an abstract argument field. */
    public fun argDomain(fieldName: String, domain: FormalDomain) {
        argsDomains[fieldName] = domain
    }

    /** Declares a finite domain for an abstract result field. */
    public fun resultDomain(fieldName: String, domain: FormalDomain) {
        resultDomains[fieldName] = domain
    }

    internal fun build(): FormalToolDeclaration = FormalToolDeclaration(
        name = name,
        effect = effect,
        guard = guard,
        outcomes = outcomes.toList(),
        argsDomains = argsDomains.toMap(),
        resultDomains = resultDomains.toMap(),
        onRejected = onRejected,
        allowedNodes = allowedNodes.toSet()
    )
}

/**
 * Builder for a single [ToolOutcome]. Obtained via [ToolDeclarationBuilder.outcome].
 */
@FormalContractDsl
public class ToolOutcomeBuilder(private val name: String) {
    private val slotUpdates = mutableMapOf<String, String>()
    private var nextNode: String? = null

    /**
     * Declares that when this outcome fires the given slot is updated to [value].
     * [value] must be a valid domain value string for the slot's declared domain.
     */
    public fun update(slotName: String, value: String) {
        slotUpdates[slotName] = value
    }

    /**
     * Declares the graph node the agent transitions to after this outcome.
     * The node must be declared in the contract's graph block.
     */
    public fun nextNode(nodeName: String) {
        nextNode = nodeName
    }

    internal fun build(): ToolOutcome = ToolOutcome(
        name = name,
        slotUpdates = slotUpdates.toMap(),
        nextNode = nextNode
    )
}

// ---------------------------------------------------------------------------
// Graph contract builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class GraphContractBuilder {
    private val nodes = mutableSetOf<String>()
    private var initialNode: String? = null
    private val terminalNodes = mutableSetOf<String>()
    private val edges = mutableListOf<GraphEdge>()

    /** Declares a control-flow node. */
    public fun node(name: String) {
        nodes += name
    }

    /** Sets the initial node (also adds it to the node set). */
    public fun initial(name: String) {
        nodes += name
        initialNode = name
    }

    /** Marks a node as terminal (also adds it to the node set). */
    public fun terminal(name: String) {
        nodes += name
        terminalNodes += name
    }

    /**
     * Declares a directed navigation edge from [from] to [to].
     *
     * Both nodes must be declared (via [node], [initial], or [terminal]) before or after the edge.
     * The [GraphContract] validates that all referenced nodes are present.
     *
     * @param from   Source node name.
     * @param to     Target node name.
     * @param action Optional PRISM action label for the transition (null → internal `[]`).
     * @param guard  Optional predicate that must hold for the edge to fire.
     */
    public fun edge(
        from: String,
        to: String,
        action: String? = null,
        guard: PropertyExpression? = null
    ) {
        edges += GraphEdge(from = from, to = to, action = action, guard = guard)
    }

    internal fun build(): GraphContract {
        val init = requireNotNull(initialNode) { "graph { } block must call initial(\"...\") " }
        return GraphContract(
            nodes = nodes.toSet(),
            initialNode = init,
            terminalNodes = terminalNodes.toSet(),
            edges = edges.toList()
        )
    }
}

// ---------------------------------------------------------------------------
// Stack contract builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class StackContractBuilder {
    private val frameKinds = mutableSetOf<String>()
    private var maxDepth: Int? = null

    /** Declares a frame kind that may be pushed on the stack. */
    public fun frameKind(name: String) {
        frameKinds += name
    }

    /** Sets an optional maximum stack depth (null = unbounded). */
    public fun maxDepth(depth: Int) {
        maxDepth = depth
    }

    internal fun build(): StackContract = StackContract(
        frameKinds = frameKinds.toSet(),
        maxDepth = maxDepth
    )
}

// ---------------------------------------------------------------------------
// Call-return contract builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class CallReturnContractBuilder {
    private val callLabels = mutableSetOf<String>()
    private val returnLabels = mutableSetOf<String>()
    private val internalLabels = mutableSetOf<String>()

    public fun call(vararg labels: String) { callLabels += labels }
    public fun ret(vararg labels: String) { returnLabels += labels }
    public fun internal(vararg labels: String) { internalLabels += labels }

    internal fun build(): CallReturnContract = CallReturnContract(
        callLabels = callLabels.toSet(),
        returnLabels = returnLabels.toSet(),
        internalLabels = internalLabels.toSet()
    )
}

// ---------------------------------------------------------------------------
// Properties builder
// ---------------------------------------------------------------------------

@FormalContractDsl
public class PropertiesBuilder {
    private val properties = mutableListOf<PropertyContract>()

    /**
     * Declares a safety property: the bad region identified by [expression] must never be reached.
     * Generates `Pmax=?[F "name"]` with expected result 0.
     */
    public fun safety(name: String, block: () -> PropertyExpression) {
        properties += PropertyContract(name, PropertyType.Safety, block())
    }

    /**
     * Declares a reachability property: the goal region identified by [expression] is observable.
     * Generates `Pmax=?[F "name"]` as a diagnostic quantity.
     */
    public fun reachability(name: String, block: () -> PropertyExpression) {
        properties += PropertyContract(name, PropertyType.Reachability, block())
    }

    internal fun build(): List<PropertyContract> = properties.toList()
}
