# agent-memory-contracts

Memory-interface contracts for agent controllers: a Kotlin DSL for declaring a contract,
a static conformance checker, and a PRISM exporter for finite-memory contracts.

This repository is the artifact of the paper
*Memory-Constrained Probabilistic Trace Models for Agentic AI*.
It is a standalone library with no dependency on any agent framework.
Version 0.1 of the artifact lived as a module inside a fork of JetBrains Koog;
[CHANGES.md](CHANGES.md) lists what changed since then.

## What the artifact does

| Component | Purpose |
|---|---|
| Contract DSL (`formalContract { ... }`) | Declares the memory class, finite slots, memory-feature policies, tools with guards and outcomes, the control graph, and properties. |
| `FormalConformanceChecker` | Checks statically that the declared configuration is compatible with the claimed memory class and returns a certificate with violations and repair suggestions. For Regular contracts it also computes an upper bound on the number of abstract states. |
| `PrismModelExporter` | For Regular contracts, writes a PRISM MDP and a property file that PRISM and Storm can read. |

The four memory classes are those of the paper:

| Class | Enforced persistent-memory interface | Enabled finite-prefix language |
|---|---|---|
| `Regular` | finite slots only | regular |
| `StackScoped` | one LIFO stack of finite frame summaries | context-free |
| `CallReturn` | a stack whose operation is determined by the action | visibly pushdown |
| `TC` | unbounded read/write store | recursively enumerable |

## Scope

The artifact covers the static path from a declared contract to a model-checker input.
The following limits are deliberate and are stated in the paper as well.

- **No transition probabilities.** The DSL has no construct for outcome probabilities.
  Every exported command has probability 1 and all choices are nondeterministic,
  so `Pmax` values are 0 or 1 and decide reachability.
  The exported model is a sound over-approximation of any closed loop
  whose steps are represented in the contract.
- **Reachability queries only.** Safety and reachability properties are both exported as
  `Pmax=? [ F "label" ];`. Liveness and other omega-regular properties are not exported.
- **Export for Regular contracts only.** Stack-Scoped, Call-Return, and TC contracts can be
  declared and checked, but no pushdown model is exported for them.
- **No runtime enforcement.** The checker is static and the library does not hook into a
  running agent. Results about the exported model carry over to a deployed agent only if the
  deployment enforces the declared guards and respects the declared abstraction.

## Replicating the results of the paper

Requirements: a JDK between 17 and 24, and either Docker or a local Storm installation.

```bash
./replicate.sh
```

The script runs the unit tests, regenerates the certificates and PRISM inputs of the booking
case study into `out/`, compares them with `expected/`, model-checks the two exported models
with Storm 1.13.0 (container image `movesrwth/storm:1.13.0`), and compares the Storm results
with `expected/`. It prints `All results match expected/.` and exits with status 0 on success.

To use a local Storm installation, run `STORM_CMD=storm ./replicate.sh`.
Without Docker and without `STORM_CMD`, the script skips model checking and exits with status 2.

The three contracts are defined in
[`BookingContracts.kt`](replication/src/main/kotlin/formalcontracts/replication/BookingContracts.kt).

| Output | Contract | Expected result |
|---|---|---|
| `booking-skeleton.*` | Minimal booking contract: slots, tools, one guard, properties; no edges and no outcome effects. | Certified, state bound 576. Storm: 3 states, 12 transitions; `actual_bad` 0, `blocked_bad` 1, `done` 0. |
| `booking-regular.*` | Complete finite-memory booking design: eight phases, five slots, six tools with outcome effects. | Certified, state bound 576. Storm: 25 states, 42 transitions; `actual_bad` 0, `blocked_bad` 1, `done` 1. |
| `booking-auto-retrieval.certificate.txt` | Minimal contract with automatic long-term-memory retrieval. | Rejected with `LONG_TERM_MEMORY_AUTO_RETRIEVAL_FORBIDDEN`; no model is exported. |

The state bound is the number of graph nodes times the product of the slot domain sizes:
576 = 8 x (2 x 2 x 3 x 3 x 2).
The three properties are:

- `actual_bad`: `bookFlight` was issued although the quote is not under budget or the user
  has not confirmed. The value 0 states that the guarded model cannot reach such a state.
- `blocked_bad`: the tool gate rejected an attempted `bookFlight`. The value 1 states that
  such an attempt is possible.
- `done`: a terminal node was reached. It is unreachable in the skeleton, which declares no
  transitions between nodes, and reachable in the complete design.

To run the pieces by hand:

```bash
./gradlew :core:test                      # unit tests
./gradlew :replication:run --args=out     # certificates, .prism and .props files in out/
storm --prism out/booking-regular.prism --prop out/booking-regular.props --engine sparse
```

## Using the library

```kotlin
val contract = formalContract("flight-booking") {
    memoryClass = MemoryClass.Regular

    slots {
        enum("quote", listOf("none", "under", "over"))
        bool("confirmed")
    }

    prompt { mode = PromptMode.ContractOnly; forbidAllUnbounded() }

    graph {
        node("Search"); node("Confirm")
        initial("Search")
        terminal("Booked"); terminal("Exit"); terminal("Blocked")
    }

    tools {
        tool("searchFlights", ToolEffect.ReadOnlyExternal) {
            at("Search")
            outcome("underBudget") { update("quote", "under"); nextNode("Confirm") }
            outcome("overBudget") { update("quote", "over"); nextNode("Exit") }
        }
        tool("askConfirm", ToolEffect.Pure) {
            at("Confirm")
            outcome("confirmYes") { update("confirmed", "true") }
            outcome("confirmNo") { nextNode("Exit") }
        }
        tool("bookFlight", ToolEffect.IrreversibleExternal) {
            at("Confirm")
            enabledWhen { slotEq("quote", "under") and slotEq("confirmed", "true") }
            outcome("booked") { nextNode("Booked") }
            onRejected(RejectionAction.EmitLabel("reject_invalid", nextNode = "Blocked"))
        }
    }

    properties {
        safety("actual_bad") {
            action("bookFlight") and
                not(slotEq("quote", "under") and slotEq("confirmed", "true"))
        }
        reachability("done") { nodeIn("Booked", "Exit", "Blocked") }
    }
}

val certificate = FormalConformanceChecker().check(contract)
println(certificate.summary())

val exporter = PrismModelExporter()
File("model.prism").writeText(exporter.exportModel(contract, certificate))
File("model.props").writeText(exporter.exportProperties(contract))
```

### How a contract becomes a model

- The abstract state is the current graph node together with the values of the declared slots.
- Each tool is an abstract action. `at(...)` lists the nodes at which it can be attempted;
  without it the tool can be attempted at every non-terminal node.
- Each `outcome` of a tool is an abstract perception. It becomes one command that applies the
  declared slot updates and node change. Several outcomes of one tool are nondeterministic
  alternatives.
- `enabledWhen { ... }` is the guard enforced by the tool gate. A guarded tool also yields a
  rejection command, enabled exactly when the guard is false, which emits the rejection label
  and moves to the node given in `EmitLabel(label, nextNode)`, if any.
- `edge(from, to, action)` adds a command that changes the node.
- Terminal nodes are absorbing.
- The variable `last_action` records the last action so that properties can refer to actions.
  It is model instrumentation and is not part of the state bound.

### What the checker rejects for a Regular contract

| Declared feature | Rejected setting |
|---|---|
| Slots, tool arguments, tool results | any unbounded domain |
| Prompt construction | full history, history compression, raw tool results, raw tool transcripts, or any unbounded prompt source that is not forbidden |
| Agent memory (fact store) | unrestricted mode, loading all facts, automatic fact detection, facts with unbounded domains |
| Long-term memory (retrieval) | automatic retrieval, automatic ingestion, prompt augmentation without a finite record domain |
| Persistence and checkpoints | full checkpoints, message history in checkpoints |
| Tools and graph | outcomes, node restrictions, or rejection targets that name undeclared nodes or slots; outcome values outside the slot domain |
| Guards and properties | references to undeclared slots, domain values, nodes, or actions |

For a Call-Return contract the checker additionally requires that every action is assigned to
exactly one of the call, return, and internal classes.

## Layout

```
core/          contract model, DSL, conformance checker, PRISM exporter, unit tests
replication/   the booking contracts of the paper and the runner that regenerates out/
expected/      expected certificates, PRISM inputs, and Storm results
replicate.sh   one-command replication
```

## License

Apache License 2.0; see [LICENSE.txt](LICENSE.txt).
