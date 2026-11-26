---
name: agent-work-packages
description: >-
  Use when a spec or architecture must be turned into a backlog that several
  coding agents can implement in parallel: self-contained work packages with
  contracts, acceptance criteria, dependencies and parallel lanes.
---
# Agent work packages

Goal: each package can be handed to a coding agent that has never seen the project, and agents working in parallel don't collide.

## 1. Freeze contracts first
- Before splitting work, fix the shared contracts: API specs (OpenAPI), event schemas and envelope, DB schemas/migrations ownership, shared libraries, naming glossary.
- Package WP-00 "contracts & scaffolding" lands first; everything else depends on it. Contract changes later go through a dedicated package, never ad hoc.

## 2. Cut packages along ownership boundaries
- One package = one module/service area + its tests, ideally 0.5-2 agent-days.
- No two parallel packages edit the same files. If they must, sequence them or extract the shared part into its own package.
- Vertical slices (API -> domain -> persistence -> events -> tests) beat horizontal layers.

## 3. Package template
```
## WP-xx <title>
- Goal: one sentence, user-visible outcome
- Lane / depends on: WP-.., WP-..   | Can run in parallel with: ..
- Context to read: links to spec notes (contracts, flows, ADRs)
- Scope: exact repo paths/modules to create or change; explicitly out of scope
- Contracts to implement/consume: endpoints, events, tables (link, don't paraphrase)
- Steps: ordered, concrete
- Acceptance criteria: testable bullets (Given/When/Then)
- Tests to write: unit/integration/contract/e2e with names
- Definition of done: build + tests green, lint, coverage target, docs/status note updated
- Risks / open questions
```

## 4. Plan the lanes
- Draw the dependency graph (mermaid `flowchart LR`) and group into lanes that can run simultaneously; mark the critical path.
- Add integration checkpoints where lanes merge (an end-to-end test that must pass).

## 5. Agent brief (AGENTS.md)
One file every agent reads first: repo layout, build/test/run commands, coding conventions, branching and commit rules, how to run the stack locally, definition of done, where the specs live, and the rule "don't change a shared contract outside its package".

## 6. Track
A status table (WP, owner/agent, branch, state, PR link) that is updated when a package is done.
