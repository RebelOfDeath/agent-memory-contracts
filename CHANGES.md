# Changes

## 0.2.0

Changes relative to version 0.1, which was the module `agents-features-formal-contracts`
in a fork of JetBrains Koog.

Structure

- The module is now a standalone Gradle project. It never imported Koog code, and the build no
  longer requires the Koog repository. The package is `formalcontracts` and the contract class
  is `FormalContract` (formerly `KoogFormalContract`).
- A `replication` module and `replicate.sh` regenerate the results of the paper and compare
  them with `expected/`.

Fixes to the PRISM export

- Property queries are terminated by `;`. Storm 1.13.0 rejected the property files generated
  by version 0.1.
- A rejection command is generated only for tools that have a guard. Version 0.1 also emitted
  an always-enabled rejection command for every unguarded tool, which added spurious
  transitions (15 instead of 12 in the booking skeleton).
- Terminal nodes get an explicit absorbing command, and `node_terminal` is defined even when a
  contract declares no terminal nodes.
- Actions of graph edges are recorded in `last_action`, so properties can refer to them.
- The header states the model kind as "guard/action skeleton MDP" when no edge and no outcome
  effect is declared, and states that all commands have probability 1.

Additions to the DSL

- `at(...)` restricts a tool to graph nodes.
- `RejectionAction.EmitLabel(label, nextNode)` gives the node entered after a rejected attempt.

Additions to the checker

- Guards and properties that refer to undeclared slots, values, nodes, or actions are rejected
  (`UNRESOLVED_REFERENCE`). The exporter translates such a reference to `false`, which in
  version 0.1 could make a safety property hold trivially.
- Outcome values outside the slot domain are rejected (`OUTCOME_INVALID_SLOT_VALUE`).
  Version 0.1 dropped such updates silently.
- Undeclared nodes in `at(...)` and in rejection targets are rejected.
- Call-Return contracts must assign every action to exactly one of the call, return, and
  internal classes (`CALL_RETURN_LABEL_MISMATCH`).