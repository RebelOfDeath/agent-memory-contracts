package formalcontracts

import formalcontracts.certificate.CertificateStatus
import formalcontracts.checker.FormalConformanceChecker
import formalcontracts.contract.RejectionAction
import formalcontracts.contract.ToolEffect
import formalcontracts.contract.action
import formalcontracts.contract.and
import formalcontracts.contract.nodeIn
import formalcontracts.contract.not
import formalcontracts.contract.slotEq
import formalcontracts.dsl.formalContract
import formalcontracts.export.PrismModelExporter
import formalcontracts.model.MemoryClass
import formalcontracts.policy.AgentMemoryMode
import formalcontracts.policy.MemoryAccess
import formalcontracts.policy.PersistenceMode
import formalcontracts.policy.PromptMode
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrismModelExporterTest {

    private val exporter = PrismModelExporter()
    private val checker  = FormalConformanceChecker()

    // -----------------------------------------------------------------------
    // Shared contract builder (booking agent from the paper)
    // -----------------------------------------------------------------------

    private fun bookingContract() = formalContract("flight-booking") {
        memoryClass = MemoryClass.Regular

        slots {
            bool("destKnown",  initial = false)
            bool("dateKnown",  initial = false)
            enum("budget",  listOf("missing", "under", "over"),  initial = "missing")
            enum("quote",   listOf("none", "under", "over"),     initial = "none")
            bool("confirmed", initial = false)
        }

        prompt {
            mode = PromptMode.ContractOnly
            forbidAllUnbounded()
        }

        persistence   { mode = PersistenceMode.Disabled }
        agentMemory   { mode = AgentMemoryMode.Disabled }
        longTermMemory {
            retrieval = MemoryAccess.Disabled
            ingestion = MemoryAccess.Disabled
        }

        tools {
            tool("searchFlights", ToolEffect.ReadOnlyExternal) {
                outcomes("underBudget", "overBudget", "toolFailure")
            }
            tool("bookFlight", ToolEffect.IrreversibleExternal) {
                enabledWhen { slotEq("quote", "under") and slotEq("confirmed", "true") }
                outcomes("booked")
                onRejected(RejectionAction.EmitLabel("reject_invalid"))
            }
        }

        graph {
            node("GetDest"); node("GetDate"); node("GetBudget")
            node("Search"); node("Confirm")
            initial("GetDest")
            terminal("Booked"); terminal("Exit"); terminal("Blocked")
        }

        properties {
            safety("actual_bad") {
                action("bookFlight") and not(
                    slotEq("quote", "under") and slotEq("confirmed", "true")
                )
            }
            reachability("blocked_bad") { action("reject_invalid") }
            reachability("done") { nodeIn("Booked", "Exit", "Blocked") }
        }
    }

    // -----------------------------------------------------------------------
    // Model type and header
    // -----------------------------------------------------------------------

    @Test
    fun testExportModelStartsWithMdp() {
        val model = exporter.exportModel(bookingContract())
        assertTrue(model.contains("mdp"), "Expected 'mdp' model type declaration")
    }

    @Test
    fun testExportModelHeaderContainsContractId() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "flight-booking")
    }

    @Test
    fun testExportModelHeaderContainsMemoryClass() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "Regular")
    }

    @Test
    fun testExportModelHeaderContainsStateSpaceBoundWhenCertificateProvided() {
        val contract = bookingContract()
        val cert = checker.check(contract)
        assertEquals(CertificateStatus.Certified, cert.status)
        val model = exporter.exportModel(contract, cert)
        assertContains(model, cert.stateSpaceBound.toString())
    }

    // -----------------------------------------------------------------------
    // Node encoding
    // -----------------------------------------------------------------------

    @Test
    fun testExportModelInitialNodeIsEncodedAsZero() {
        val model = exporter.exportModel(bookingContract())
        // The header must document "0 = GetDest [initial]"
        assertTrue(
            model.contains("0 = GetDest"),
            "Expected '0 = GetDest' in node encoding header"
        )
    }

    @Test
    fun testExportModelTerminalNodesAppearInHeader() {
        val model = exporter.exportModel(bookingContract())
        assertTrue(model.contains("Booked"),  "Expected Booked in node encoding")
        assertTrue(model.contains("Exit"),    "Expected Exit in node encoding")
        assertTrue(model.contains("Blocked"), "Expected Blocked in node encoding")
    }

    @Test
    fun testNodeVariableRangeCoversAllNodes() {
        val contract = bookingContract()
        val model = exporter.exportModel(contract)
        // 8 nodes → range [0..7]
        val nodeCount = contract.graphContract.nodes.size
        assertContains(model, "node : [0..${nodeCount - 1}]")
    }

    // -----------------------------------------------------------------------
    // Slot variables
    // -----------------------------------------------------------------------

    @Test
    fun testBoolSlotEmittedAsBoolVariable() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "destKnown : bool init false")
        assertContains(model, "confirmed : bool init false")
    }

    @Test
    fun testEnumSlotEmittedAsIntRangeVariable() {
        val model = exporter.exportModel(bookingContract())
        // budget: missing=0, under=1, over=2  → [0..2] init 0
        assertContains(model, "budget : [0..2] init 0")
        // quote: none=0, under=1, over=2 → [0..2] init 0
        assertContains(model, "quote : [0..2] init 0")
    }

    @Test
    fun testEnumSlotEncodingAppearsInHeader() {
        val model = exporter.exportModel(bookingContract())
        // Header must contain the encoding comment for enum slots
        assertContains(model, "budget: 0=missing, 1=under, 2=over")
        assertContains(model, "quote: 0=none, 1=under, 2=over")
    }

    // -----------------------------------------------------------------------
    // Tool transitions
    // -----------------------------------------------------------------------

    @Test
    fun testExportModelContainsToolActionLabels() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "[searchFlights]")
        assertContains(model, "[bookFlight]")
    }

    @Test
    fun testToolGuardTranslatedToIntegerComparison() {
        val model = exporter.exportModel(bookingContract())
        // bookFlight guard: slotEq("quote","under") → quote=1, slotEq("confirmed","true") → confirmed=true
        assertContains(model, "quote=1")
        assertContains(model, "confirmed=true")
    }

    @Test
    fun testRejectionLabelTransitionEmitted() {
        val model = exporter.exportModel(bookingContract())
        // reject_invalid must appear as an action label
        assertContains(model, "[reject_invalid]")
    }

    @Test
    fun testRejectionGuardIsNegationOfToolGuard() {
        val model = exporter.exportModel(bookingContract())
        // The reject_invalid transition must have a negated guard
        // We verify it contains both the rejection label and a negation operator
        val rejectLine = model.lines().first { it.trimStart().startsWith("[reject_invalid]") }
        assertContains(rejectLine, "!")
    }

    @Test
    fun testToolsWithoutGuardHaveNoExtraGuardInTransition() {
        val model = exporter.exportModel(bookingContract())
        // searchFlights has no guard → its transition guard is just "!node_terminal"
        val searchLine = model.lines().first { it.trimStart().startsWith("[searchFlights]") }
        assertFalse(
            searchLine.contains("quote") || searchLine.contains("confirmed"),
            "searchFlights transition should not reference slot guards"
        )
    }

    // -----------------------------------------------------------------------
    // Property labels
    // -----------------------------------------------------------------------

    @Test
    fun testPropertyLabelsEmitted() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "label \"actual_bad\"")
        assertContains(model, "label \"blocked_bad\"")
        assertContains(model, "label \"done\"")
    }

    @Test
    fun testSafetyLabelContainsActionAndSlotPredicates() {
        val model = exporter.exportModel(bookingContract())
        // actual_bad = action("bookFlight") and not(quote=under and confirmed=true)
        // buildActionNames sorts tool names alphabetically: bookFlight=1, searchFlights=2
        // reject_invalid (EmitLabel) is appended after tools: index 3
        val labelLine = model.lines().first { it.startsWith("label \"actual_bad\"") }
        assertContains(labelLine, "last_action=1")   // bookFlight is index 1 (alphabetically first)
        assertContains(labelLine, "quote=1")
        assertContains(labelLine, "confirmed=true")
    }

    @Test
    fun testReachabilityLabelDoneUsesNodeInSet() {
        val model = exporter.exportModel(bookingContract())
        // done = nodeIn("Booked","Exit","Blocked") → node=X | node=Y | node=Z
        val labelLine = model.lines().first { it.startsWith("label \"done\"") }
        assertContains(labelLine, "node=")
        assertContains(labelLine, "|")
    }

    @Test
    fun testLastActionVariableEmittedWhenActionPredicatesPresent() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "last_action : [0..")
    }

    @Test
    fun testLastActionVariableNotEmittedWhenNoActionPredicates() {
        val contract = formalContract("simple") {
            memoryClass = MemoryClass.Regular
            slots { bool("active") }
            prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
            persistence   { mode = PersistenceMode.Disabled }
            agentMemory   { mode = AgentMemoryMode.Disabled }
            longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
            graph { initial("Start"); terminal("End") }
            // Only slot-based and node-based properties — no action predicates
            properties {
                safety("bad") { slotEq("active", "true") }
                reachability("goal") { nodeIn("End") }
            }
        }
        val model = exporter.exportModel(contract)
        assertFalse(
            model.contains("last_action"),
            "last_action should not be emitted when no ActionPredicate properties exist"
        )
    }

    // -----------------------------------------------------------------------
    // Terminal formula
    // -----------------------------------------------------------------------

    @Test
    fun testTerminalFormulaEmitted() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "formula node_terminal =")
    }

    // -----------------------------------------------------------------------
    // Properties file (exportProperties)
    // -----------------------------------------------------------------------

    @Test
    fun testExportPropertiesContainsPmaxQuery() {
        val props = exporter.exportProperties(bookingContract())
        // Count literal "Pmax=? [" occurrences — one per property
        val occurrences = props.split("Pmax=? [").size - 1
        assertEquals(
            3, occurrences,
            "Expected one Pmax=? query per property (3 total)"
        )
    }

    @Test
    fun testExportPropertiesAnnotatesSafetyWithExpectedZeroNote() {
        val props = exporter.exportProperties(bookingContract())
        // The safety annotation should mention that the answer should be 0
        assertContains(props, "answer should be 0")
    }

    @Test
    fun testExportPropertiesContainsAllPropertyNames() {
        val props = exporter.exportProperties(bookingContract())
        assertContains(props, "\"actual_bad\"")
        assertContains(props, "\"blocked_bad\"")
        assertContains(props, "\"done\"")
    }

    @Test
    fun testExportPropertiesHeaderContainsContractId() {
        val props = exporter.exportProperties(bookingContract())
        assertContains(props, "flight-booking")
    }

    // -----------------------------------------------------------------------
    // TC and StackScoped contracts
    // -----------------------------------------------------------------------

    @Test
    fun testTcContractEmitsWarningInModel() {
        val contract = formalContract("research-agent") {
            memoryClass = MemoryClass.TC
            slots { bool("running") }
            prompt { mode = PromptMode.FullHistory }
            persistence { mode = PersistenceMode.FullCheckpointAllowed }
            agentMemory { mode = AgentMemoryMode.Unrestricted }
            longTermMemory {
                retrieval = MemoryAccess.Automatic
                ingestion = MemoryAccess.Automatic
                allowPromptAugmentation = true
            }
            graph { initial("Start"); terminal("Done") }
        }
        val model = exporter.exportModel(contract)
        assertContains(model, "WARNING")
        assertContains(model, "TC")
    }

    @Test
    fun testStackScopedContractEmitsNoteInModel() {
        val contract = formalContract("stack-agent") {
            memoryClass = MemoryClass.StackScoped
            slots { bool("active") }
            prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
            persistence   { mode = PersistenceMode.Disabled }
            agentMemory   { mode = AgentMemoryMode.Disabled }
            longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
            stack { frameKind("TaskFrame") }
            graph { initial("Start"); terminal("End") }
        }
        val model = exporter.exportModel(contract)
        assertContains(model, "NOTE")
        assertContains(model, "StackScoped")
    }

    // -----------------------------------------------------------------------
    // Module name sanitization
    // -----------------------------------------------------------------------

    @Test
    fun testModuleNameSanitizesHyphens() {
        val model = exporter.exportModel(bookingContract())
        // Contract id "flight-booking" → module name "flight_booking"
        assertContains(model, "module flight_booking")
    }

    // -----------------------------------------------------------------------
    // End-to-end: exported model is self-consistent
    // -----------------------------------------------------------------------

    @Test
    fun testExportedModelContainsEndmodule() {
        val model = exporter.exportModel(bookingContract())
        assertContains(model, "endmodule")
    }

    @Test
    fun testExportedModelStructureOrder() {
        val model = exporter.exportModel(bookingContract())
        val lines = model.lines()

        // Find line indices for structural markers (non-comment lines)
        val mdpLineIdx       = lines.indexOfFirst { it.trim() == "mdp" }
        val moduleLineIdx    = lines.indexOfFirst { it.startsWith("module ") }
        val endmoduleLineIdx = lines.indexOfFirst { it.trim() == "endmodule" }
        // Label declarations start a line with 'label "' (not inside a comment)
        val labelLineIdx     = lines.indexOfFirst { it.startsWith("label \"") }

        assertTrue(mdpLineIdx       >= 0,                "mdp declaration not found")
        assertTrue(moduleLineIdx    >= 0,                "module declaration not found")
        assertTrue(endmoduleLineIdx >= 0,                "endmodule not found")
        assertTrue(labelLineIdx     >= 0,                "label declaration not found")
        assertTrue(mdpLineIdx       < moduleLineIdx,     "mdp must precede module")
        assertTrue(moduleLineIdx    < endmoduleLineIdx,  "module must precede endmodule")
        assertTrue(endmoduleLineIdx < labelLineIdx,      "endmodule must precede labels")
    }

    // -----------------------------------------------------------------------
    // Concrete transitions — graph edges
    // -----------------------------------------------------------------------

    /** Minimal contract with two nodes and one declared edge. */
    private fun edgeContract() = formalContract("edge-test") {
        memoryClass = MemoryClass.Regular
        slots { bool("active") }
        prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
        persistence   { mode = PersistenceMode.Disabled }
        agentMemory   { mode = AgentMemoryMode.Disabled }
        longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
        graph {
            node("Start"); node("Middle")
            initial("Start")
            terminal("Done"); terminal("Middle")
            edge("Start", "Middle", action = "proceed")
        }
    }

    @Test
    fun testGraphEdgeGeneratesConcreteNodeTransition() {
        val model = exporter.exportModel(edgeContract())
        // Edge Start→Middle should produce a [proceed] command with (node'=X)
        val edgeLine = model.lines().first { it.trimStart().startsWith("[proceed]") }
        // The transition must update node to the index of "Middle" (not node'=node)
        assertFalse(edgeLine.contains("node'=node"), "Edge transition must not be a self-loop placeholder")
        assertTrue(edgeLine.contains("node'="), "Edge transition must contain a concrete node update")
    }

    @Test
    fun testGraphEdgeGuardAppearsInTransition() {
        val contract = formalContract("guarded-edge") {
            memoryClass = MemoryClass.Regular
            slots { bool("ready") }
            prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
            persistence   { mode = PersistenceMode.Disabled }
            agentMemory   { mode = AgentMemoryMode.Disabled }
            longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
            graph {
                node("Idle"); node("Work")
                initial("Idle")
                terminal("Work")
                edge("Idle", "Work", guard = slotEq("ready", "true"))
            }
        }
        val model = exporter.exportModel(contract)
        // The internal edge transition should contain the guard predicate
        val edgeLine = model.lines().first { it.trimStart().startsWith("[]") }
        assertContains(edgeLine, "ready=true")
    }

    @Test
    fun testConcreteModelHeaderAnnotatesModelKind() {
        val contract = edgeContract()
        val model = exporter.exportModel(contract)
        assertContains(model, "concrete MDP")
    }

    @Test
    fun testSkeletonModelHeaderAnnotatesModelKind() {
        // A contract with no edges and no declared outcomes → skeleton
        val contract = formalContract("skeleton") {
            memoryClass = MemoryClass.Regular
            tools { tool("doIt", ToolEffect.ReadOnlyExternal) { /* no outcomes */ } }
            graph { initial("S"); terminal("E") }
        }
        val model = exporter.exportModel(contract)
        assertContains(model, "guard/action skeleton MDP")
    }

    // -----------------------------------------------------------------------
    // Concrete transitions — tool outcomes with slot updates
    // -----------------------------------------------------------------------

    /** Contract where searchFlights updates the 'quote' slot with concrete values. */
    private fun concreteOutcomeContract() = formalContract("concrete-booking") {
        memoryClass = MemoryClass.Regular
        slots {
            enum("quote", listOf("none", "under", "over"), initial = "none")
            bool("confirmed", initial = false)
        }
        prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }
        persistence   { mode = PersistenceMode.Disabled }
        agentMemory   { mode = AgentMemoryMode.Disabled }
        longTermMemory { retrieval = MemoryAccess.Disabled; ingestion = MemoryAccess.Disabled }
        tools {
            tool("searchFlights", ToolEffect.ReadOnlyExternal) {
                outcome("underBudget") { update("quote", "under") }
                outcome("overBudget")  { update("quote", "over")  }
                outcome("toolFailure") { /* no slot update — stays none */ }
            }
            tool("bookFlight", ToolEffect.IrreversibleExternal) {
                enabledWhen { slotEq("quote", "under") and slotEq("confirmed", "true") }
                outcome("booked") { nextNode("Booked") }
                onRejected(RejectionAction.EmitLabel("reject_invalid"))
            }
        }
        graph {
            node("Search"); node("Confirm")
            initial("Search")
            terminal("Booked"); terminal("Exit")
            edge("Search", "Confirm")
            edge("Confirm", "Exit")
        }
        properties {
            safety("bad") {
                action("bookFlight") and not(
                    slotEq("quote", "under") and slotEq("confirmed", "true")
                )
            }
        }
    }

    @Test
    fun testOutcomeSlotUpdateGeneratesConcreteAssignment() {
        val model = exporter.exportModel(concreteOutcomeContract())
        // quote: none=0, under=1, over=2
        // underBudget outcome → (quote'=1)
        assertContains(model, "(quote'=1)")
        // overBudget outcome → (quote'=2)
        assertContains(model, "(quote'=2)")
    }

    @Test
    fun testOutcomeNextNodeGeneratesConcreteNodeUpdate() {
        val model = exporter.exportModel(concreteOutcomeContract())
        // bookFlight outcome "booked" has nextNode("Booked")
        // Booked should be assigned a specific node index  — not node'=node
        // Verify the booked transition has a concrete node update
        val lines = model.lines()
        // Find the comment line "// Outcome: booked" then the next command line
        val outcomeCommentIdx = lines.indexOfFirst { it.contains("// Outcome: booked") }
        assertTrue(outcomeCommentIdx >= 0, "Expected '// Outcome: booked' comment in model")
        val commandLine = lines.drop(outcomeCommentIdx + 1).first { it.trimStart().startsWith("[bookFlight]") }
        assertTrue(commandLine.contains("node'="), "Booked outcome must have concrete (node'=X)")
        assertFalse(commandLine.contains("node'=node"), "Booked outcome must not be a self-loop")
    }

    @Test
    fun testNameOnlyOutcomeWithNoUpdatesIsNotSkeleton() {
        val model = exporter.exportModel(concreteOutcomeContract())
        // toolFailure has no slot updates and no nextNode but outcomes list is non-empty
        // The tool should not emit a TODO skeleton comment
        assertFalse(
            model.contains("TODO: Add outcome"),
            "Tool with declared outcomes must not emit skeleton TODO comment"
        )
    }

    @Test
    fun testToolWithNoOutcomesEmitsActionOnlyCommand() {
        val contract = formalContract("skeleton-tool") {
            memoryClass = MemoryClass.Regular
            tools { tool("act", ToolEffect.ReadOnlyExternal) { /* no outcomes */ } }
            graph { initial("S"); terminal("E") }
        }
        val model = exporter.exportModel(contract)
        assertContains(model, "No outcomes declared")
        assertContains(model, "[act] !node_terminal -> true;")
    }

    @Test
    fun testConcreteOutcomeContractCertifies() {
        val cert = checker.check(concreteOutcomeContract())
        assertTrue(cert.isCertified, "Concrete outcome contract should certify. Violations: ${cert.violations}")
    }

    @Test
    fun testMultipleOutcomesShareSameActionLabel() {
        val model = exporter.exportModel(concreteOutcomeContract())
        // underBudget, overBudget, toolFailure → all share [searchFlights]
        val searchLines = model.lines().filter { it.trimStart().startsWith("[searchFlights]") }
        assertEquals(3, searchLines.size, "Expected 3 [searchFlights] commands (one per outcome)")
    }
}
