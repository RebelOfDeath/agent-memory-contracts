package formalcontracts.contract

import kotlinx.serialization.Serializable

/**
 * A directed edge in the agent's control-flow graph.
 *
 * Graph edges represent "internal" navigation decisions — the agent (or LLM) moving from one
 * node to another without a tool call. They translate to unlabeled (or labeled) MDP commands
 * in the PRISM export: `[action?] node=FROM & !node_terminal & <guard?> -> (node'=TO);`
 *
 * @param from Source node name (must be declared in [GraphContract.nodes]).
 * @param to   Target node name (must be declared in [GraphContract.nodes]).
 * @param action Optional PRISM action label for the transition. Null emits `[]` (internal).
 * @param guard  Optional predicate over the abstract state that must hold for this edge to fire.
 */
@Serializable
public data class GraphEdge(
    val from: String,
    val to: String,
    val action: String? = null,
    val guard: PropertyExpression? = null
) {
    init {
        require(from.isNotBlank()) { "GraphEdge.from must not be blank" }
        require(to.isNotBlank())   { "GraphEdge.to must not be blank" }
        require(from != to || guard != null) {
            "Self-loop edge '$from' → '$to' must have a guard to avoid infinite non-termination"
        }
    }
}

/**
 * Declares the finite graph structure of the agent's control flow.
 *
 * For Regular contracts the graph must be finite (which it always is when declared here).
 * The set of [nodes] provides the list of reachable control-flow nodes that the conformance
 * checker will verify against the actual strategy graph.
 *
 * [edges] are optional. When present the PRISM exporter generates concrete `(node'=X)`
 * transitions; when absent each tool transition uses `(node'=node)` placeholders.
 *
 * @param nodes        All control-flow node names declared in this contract.
 * @param initialNode  The starting node (must be a member of [nodes]).
 * @param terminalNodes Nodes from which no further interaction is expected (must ⊆ [nodes]).
 * @param edges        Directed navigation edges between nodes. Every [GraphEdge.from] and
 *                     [GraphEdge.to] must be a member of [nodes].
 */
@Serializable
public data class GraphContract(
    val nodes: Set<String>,
    val initialNode: String,
    val terminalNodes: Set<String>,
    val edges: List<GraphEdge> = emptyList()
) {
    init {
        require(nodes.isNotEmpty()) { "GraphContract must declare at least one node" }
        require(initialNode in nodes) { "initialNode '$initialNode' must be declared in nodes" }
        require(terminalNodes.all { it in nodes }) {
            "All terminal nodes must be declared in nodes; unknown: ${terminalNodes - nodes}"
        }
        val badEdges = edges.filter { it.from !in nodes || it.to !in nodes }
        require(badEdges.isEmpty()) {
            "Graph edges reference undeclared nodes: " +
                badEdges.joinToString { "'${it.from}' → '${it.to}'" }
        }
    }
}

/**
 * Declares the stack alphabet and optional depth bound for stack-scoped contracts.
 *
 * @param frameKinds Finite set of frame kinds that may be pushed on the stack.
 * @param maxDepth Optional bound on stack depth; null means unbounded LIFO.
 */
@Serializable
public data class StackContract(
    val frameKinds: Set<String>,
    val maxDepth: Int? = null
) {
    init {
        require(frameKinds.isNotEmpty()) { "StackContract must declare at least one frame kind" }
        if (maxDepth != null) require(maxDepth > 0) { "maxDepth must be positive" }
    }
}

/**
 * Declares the label partition required by the visibly pushdown discipline.
 *
 * Every interaction label must be classified as exactly one of call, return, or internal.
 * The partition is what makes the stack action observable from the label alone.
 *
 * @param callLabels Labels that must push exactly one frame.
 * @param returnLabels Labels that must pop exactly one frame.
 * @param internalLabels Labels that must leave the stack height unchanged.
 */
@Serializable
public data class CallReturnContract(
    val callLabels: Set<String>,
    val returnLabels: Set<String>,
    val internalLabels: Set<String>
) {
    init {
        val call = callLabels
        val ret = returnLabels
        val internal = internalLabels
        val intersectCallRet = call intersect ret
        val intersectCallInt = call intersect internal
        val intersectRetInt = ret intersect internal
        require(intersectCallRet.isEmpty()) {
            "Call and return label sets must be disjoint; overlap: $intersectCallRet"
        }
        require(intersectCallInt.isEmpty()) {
            "Call and internal label sets must be disjoint; overlap: $intersectCallInt"
        }
        require(intersectRetInt.isEmpty()) {
            "Return and internal label sets must be disjoint; overlap: $intersectRetInt"
        }
    }

    /** All labels across all three classes. */
    public val allLabels: Set<String> get() = callLabels + returnLabels + internalLabels
}
