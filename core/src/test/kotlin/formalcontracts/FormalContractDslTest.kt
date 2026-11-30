package formalcontracts

import formalcontracts.contract.GraphEdge
import formalcontracts.contract.PropertyType
import formalcontracts.contract.RejectionAction
import formalcontracts.contract.ToolEffect
import formalcontracts.contract.ToolOutcome
import formalcontracts.contract.action
import formalcontracts.contract.slotEq
import formalcontracts.dsl.formalContract
import formalcontracts.model.BoolDomain
import formalcontracts.model.MemoryClass
import formalcontracts.policy.AgentMemoryMode
import formalcontracts.policy.MemoryAccess
import formalcontracts.policy.PersistenceMode
import formalcontracts.policy.PromptMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormalContractDslTest {

    @Test
    fun testMinimalContractBuilds() {
        val contract = formalContract("minimal") {
            memoryClass = MemoryClass.Regular
            graph {
                initial("Start")
                terminal("End")
            }
        }
        assertEquals("minimal", contract.id)
        assertEquals(MemoryClass.Regular, contract.memoryClass)
        assertEquals("Start", contract.graphContract.initialNode)
        assertEquals(setOf("End"), contract.graphContract.terminalNodes)
    }

    @Test
    fun testSlotsDeclaredCorrectly() {
        val contract = formalContract("slots-test") {
            memoryClass = MemoryClass.Regular
            slots {
                bool("flag")
                enum("phase", listOf("A", "B", "C"), initial = "A")
            }
            graph { initial("S"); terminal("E") }
        }
        assertEquals(2, contract.slots.size)
        val flagSlot = contract.slot("flag")
        assertNotNull(flagSlot)
        assertEquals(BoolDomain, flagSlot.domain)
        val phaseSlot = contract.slot("phase")
        assertNotNull(phaseSlot)
    }

    @Test
    fun testToolsDeclaration() {
        val contract = formalContract("tools-test") {
            memoryClass = MemoryClass.Regular
            tools {
                tool("search", ToolEffect.ReadOnlyExternal) {
                    outcomes("found", "notFound")
                }
                tool("book", ToolEffect.IrreversibleExternal) {
                    enabledWhen { slotEq("confirmed", "true") }
                    outcomes("booked")
                    onRejected(RejectionAction.EmitLabel("reject_invalid"))
                }
            }
            graph { initial("S"); terminal("E") }
        }
        assertEquals(2, contract.toolDeclarations.size)
        val bookDecl = contract.toolDeclarations["book"]
        assertNotNull(bookDecl)
        assertEquals(ToolEffect.IrreversibleExternal, bookDecl.effect)
        assertNotNull(bookDecl.guard)
        assertEquals(setOf("booked"), bookDecl.outcomeNames)
    }

    @Test
    fun testPropertiesDeclared() {
        val contract = formalContract("props-test") {
            memoryClass = MemoryClass.Regular
            graph { initial("S"); terminal("E") }
            properties {
                safety("bad") { action("doEvil") }
                reachability("done") { slotEq("finished", "true") }
            }
        }
        assertEquals(2, contract.properties.size)
        val safety = contract.properties.find { it.name == "bad" }
        assertNotNull(safety)
        assertEquals(PropertyType.Safety, safety.type)
    }

    @Test
    fun testMissingGraphBlockThrows() {
        assertFailsWith<IllegalArgumentException> {
            formalContract("no-graph") {
                memoryClass = MemoryClass.Regular
                // no graph { } block
            }
        }
    }

    @Test
    fun testCallReturnContractWithoutStackBuildsSoCheckerCanReport() {
        // Without a stack contract, the contract builds (no constructor exception),
        // but the conformance checker will emit MISSING_STACK_CONTRACT.
        val contract = formalContract("cr-test") {
            memoryClass = MemoryClass.CallReturn
            graph { initial("S"); terminal("E") }
            callReturn { call("invoke"); ret("done"); internal("step") }
            // no stack { } block
        }
        assertEquals(MemoryClass.CallReturn, contract.memoryClass)
        assertNull(contract.stackContract)
    }

    @Test
    fun testStackScopedWithNoStackContractBuildsSoCheckerCanReport() {
        // Without a stack contract, the contract builds (no constructor exception),
        // but the conformance checker will emit MISSING_STACK_CONTRACT.
        val contract = formalContract("ss-test") {
            memoryClass = MemoryClass.StackScoped
            graph { initial("S"); terminal("E") }
            // no stack { }
        }
        assertEquals(MemoryClass.StackScoped, contract.memoryClass)
        assertNull(contract.stackContract)
    }

    @Test
    fun testCallReturnContractBuildsCorrectly() {
        val contract = formalContract("cr-agent") {
            memoryClass = MemoryClass.CallReturn
            graph { initial("Start"); terminal("Done") }
            stack { frameKind("TaskFrame"); frameKind("SubFrame") }
            callReturn {
                call("invokeTask")
                ret("taskDone")
                internal("step")
            }
        }
        assertNotNull(contract.stackContract)
        assertNotNull(contract.callReturnContract)
        assertEquals(setOf("invokeTask"), contract.callReturnContract?.callLabels)
        assertEquals(setOf("taskDone"), contract.callReturnContract?.returnLabels)
        assertEquals(setOf("step"), contract.callReturnContract?.internalLabels)
    }

    @Test
    fun testTCContractBuilds() {
        val contract = formalContract("tc-research") {
            memoryClass = MemoryClass.TC
            graph { initial("Loop"); terminal("Finished") }
        }
        assertEquals(MemoryClass.TC, contract.memoryClass)
        assertNull(contract.stackContract)
    }

    @Test
    fun testPromptPolicyBuilderIncludeSlots() {
        val contract = formalContract("prompt-test") {
            memoryClass = MemoryClass.Regular
            slots { bool("confirmed") }
            prompt {
                mode = PromptMode.ContractOnly
                includeSlots("confirmed")
                forbidAllUnbounded()
            }
            graph { initial("S"); terminal("E") }
        }
        assertTrue("confirmed" in contract.promptPolicy.includedSlots)
        assertEquals(PromptMode.ContractOnly, contract.promptPolicy.mode)
    }

    @Test
    fun testLongTermMemoryPolicySetCorrectly() {
        val contract = formalContract("ltm-test") {
            memoryClass = MemoryClass.Regular
            longTermMemory {
                retrieval = MemoryAccess.Disabled
                ingestion = MemoryAccess.Disabled
            }
            graph { initial("S"); terminal("E") }
        }
        assertEquals(MemoryAccess.Disabled, contract.longTermMemoryPolicy.retrieval)
        assertEquals(MemoryAccess.Disabled, contract.longTermMemoryPolicy.ingestion)
    }

    @Test
    fun testAgentMemoryFiniteFactsMode() {
        val contract = formalContract("am-test") {
            memoryClass = MemoryClass.Regular
            agentMemory {
                mode = AgentMemoryMode.FiniteFactsOnly
                finiteFact("loyaltyStatus", formalcontracts.model.EnumDomain(listOf("none", "silver", "gold")))
            }
            graph { initial("S"); terminal("E") }
        }
        assertEquals(AgentMemoryMode.FiniteFactsOnly, contract.agentMemoryPolicy.mode)
        assertTrue("loyaltyStatus" in contract.agentMemoryPolicy.finiteFacts)
    }

    @Test
    fun testPersistenceAbstractStateOnly() {
        val contract = formalContract("persist-test") {
            memoryClass = MemoryClass.Regular
            persistence { mode = PersistenceMode.AbstractStateOnly }
            graph { initial("S"); terminal("E") }
        }
        assertEquals(PersistenceMode.AbstractStateOnly, contract.persistencePolicy.mode)
    }

    @Test
    fun testDuplicateSlotNamesRejected() {
        assertFailsWith<IllegalArgumentException> {
            formalContract("dup-slots") {
                memoryClass = MemoryClass.Regular
                slots {
                    bool("x")
                    bool("x") // duplicate
                }
                graph { initial("S"); terminal("E") }
            }
        }
    }

    @Test
    fun testDuplicatePropertyNamesRejected() {
        assertFailsWith<IllegalArgumentException> {
            formalContract("dup-props") {
                memoryClass = MemoryClass.Regular
                graph { initial("S"); terminal("E") }
                properties {
                    reachability("done") { slotEq("x", "y") }
                    reachability("done") { slotEq("a", "b") } // duplicate
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Graph edges
    // -----------------------------------------------------------------------

    @Test
    fun testGraphEdgeAddedViaEdgeDsl() {
        val contract = formalContract("edge-test") {
            memoryClass = MemoryClass.Regular
            graph {
                node("A"); node("B"); node("C")
                initial("A")
                terminal("C")
                edge("A", "B")
                edge("B", "C", action = "proceed")
            }
        }
        assertEquals(2, contract.graphContract.edges.size)
        val first = contract.graphContract.edges[0]
        assertEquals("A", first.from)
        assertEquals("B", first.to)
        assertNull(first.action)
        val second = contract.graphContract.edges[1]
        assertEquals("B", second.from)
        assertEquals("C", second.to)
        assertEquals("proceed", second.action)
    }

    @Test
    fun testGraphEdgeWithGuard() {
        val contract = formalContract("edge-guard-test") {
            memoryClass = MemoryClass.Regular
            slots { bool("ready") }
            graph {
                node("Idle"); node("Work")
                initial("Idle")
                terminal("Work")
                edge("Idle", "Work", guard = slotEq("ready", "true"))
            }
        }
        val edge = contract.graphContract.edges.single()
        assertNotNull(edge.guard)
    }

    @Test
    fun testGraphEdgeToUndeclaredNodeThrows() {
        assertFailsWith<IllegalArgumentException> {
            formalContract("bad-edge") {
                memoryClass = MemoryClass.Regular
                graph {
                    node("A")
                    initial("A")
                    terminal("A")
                    edge("A", "UNDECLARED")
                }
            }
        }
    }

    @Test
    fun testSelfLoopEdgeWithoutGuardThrows() {
        assertFailsWith<IllegalArgumentException> {
            formalContract("self-loop") {
                memoryClass = MemoryClass.Regular
                graph {
                    node("A")
                    initial("A")
                    terminal("A")
                    edge("A", "A")  // self-loop without guard
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Outcome DSL with slot updates and nextNode
    // -----------------------------------------------------------------------

    @Test
    fun testOutcomeWithSlotUpdates() {
        val contract = formalContract("outcome-test") {
            memoryClass = MemoryClass.Regular
            slots { enum("quote", listOf("none", "under", "over"), initial = "none") }
            tools {
                tool("search", ToolEffect.ReadOnlyExternal) {
                    outcome("underBudget") {
                        update("quote", "under")
                    }
                    outcome("overBudget") {
                        update("quote", "over")
                    }
                }
            }
            graph { initial("S"); terminal("E") }
        }
        val searchDecl = contract.toolDeclarations["search"]
        assertNotNull(searchDecl)
        assertEquals(2, searchDecl.outcomes.size)
        val under = searchDecl.outcomes.find { it.name == "underBudget" }
        assertNotNull(under)
        assertEquals(mapOf("quote" to "under"), under.slotUpdates)
    }

    @Test
    fun testOutcomeWithNextNode() {
        val contract = formalContract("nextnode-test") {
            memoryClass = MemoryClass.Regular
            tools {
                tool("book", ToolEffect.IrreversibleExternal) {
                    outcome("booked") {
                        nextNode("Booked")
                    }
                }
            }
            graph {
                node("Confirm"); node("Booked")
                initial("Confirm")
                terminal("Booked")
            }
        }
        val bookDecl = contract.toolDeclarations["book"]
        assertNotNull(bookDecl)
        val booked = bookDecl.outcomes.single()
        assertEquals("Booked", booked.nextNode)
    }

    @Test
    fun testOutcomeBackwardsCompatViaOutcomesVariargsCreatesNameOnlyOutcomes() {
        val contract = formalContract("compat-test") {
            memoryClass = MemoryClass.Regular
            tools {
                tool("search", ToolEffect.ReadOnlyExternal) {
                    outcomes("found", "notFound", "error")
                }
            }
            graph { initial("S"); terminal("E") }
        }
        val decl = contract.toolDeclarations["search"]
        assertNotNull(decl)
        assertEquals(setOf("found", "notFound", "error"), decl.outcomeNames)
        // Name-only outcomes have no slot updates or nextNode
        assertTrue(decl.outcomes.all { it.slotUpdates.isEmpty() && it.nextNode == null })
    }

    @Test
    fun testOutcomeAndOutcomesCanBeMixed() {
        val contract = formalContract("mixed-outcomes") {
            memoryClass = MemoryClass.Regular
            slots { bool("flag") }
            tools {
                tool("act", ToolEffect.ReadOnlyExternal) {
                    outcomes("plain")
                    outcome("withUpdate") {
                        update("flag", "true")
                    }
                }
            }
            graph { initial("S"); terminal("E") }
        }
        val decl = contract.toolDeclarations["act"]
        assertNotNull(decl)
        assertEquals(setOf("plain", "withUpdate"), decl.outcomeNames)
        val plain = decl.outcomes.find { it.name == "plain" }
        assertNotNull(plain)
        assertTrue(plain.slotUpdates.isEmpty())
        val withUpdate = decl.outcomes.find { it.name == "withUpdate" }
        assertNotNull(withUpdate)
        assertEquals(mapOf("flag" to "true"), withUpdate.slotUpdates)
    }
}
