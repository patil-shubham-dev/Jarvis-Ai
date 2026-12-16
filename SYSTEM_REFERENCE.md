# Jarvis System Reference

Status: current system model aligned with the product vision
Last updated: 2026-12-15

Jarvis is an Android-first personal operating assistant. The Android app is the primary task interface and execution environment. The backend and web client provide provider access, orchestration support, memory services, monitoring, and configuration; they must not be described as if they can control the phone when no device bridge is connected.

## System components

### Android client

- Main chat, voice, wake-word, overlay, approval, pause, and stop surfaces.
- Accessibility service for reading UI trees and performing gestures and node actions.
- Screen capture and on-device OCR or image labeling when the tree is insufficient.
- Planner and task runner for observe, decide, act, verify, retry, pause, and completion.
- Local Room history, encrypted preferences, encrypted memory modules, and task policy enforcement.

### Cognitive services

- Provider gateway for supported AI providers and model discovery.
- Intent classification and structured task planning.
- Tool registry with risk metadata, required permissions, and verification contracts.
- Memory retrieval and write pipeline with provenance and sensitivity labels.
- Optional knowledge-source adapters, including the scoped Notion MCP integration.

### Web client

- Streaming chat, provider configuration, task timeline, and memory views.
- Monitoring and management only; it is not a substitute for the Android execution engine.

## Command lifecycle

1. The user submits a typed or spoken command.
2. Jarvis resolves the goal, constraints, relevant local memory, and approved knowledge sources.
3. The planner selects tools and produces one next action with an expected result and risk class.
4. The policy layer automatically allows safe work or pauses for exact approval.
5. Android observes the current app, performs the action, and verifies the result.
6. The loop repeats until the goal is complete, the user pauses or stops it, or a safe failure condition is reached.
7. Jarvis summarizes the result and stores only the task and memory data allowed by policy.

## Structured task contract

Every task step should carry:

- `task_id`, `goal`, `constraints`, and current state.
- Foreground package, accessibility tree summary, and optional redacted screenshot metadata.
- Recalled memory items with source, confidence, sensitivity, and timestamp.
- Tool name, arguments, required permissions, risk class, and reversibility.
- Expected result and verification method.
- Approval state, retry count, error code, and user-facing explanation.

Free-form model text may explain a step, but it must not be the only representation used to execute or authorize it.

## Memory model

Local encrypted memory is the default store for personal context, recent task state, preferences, and safety history. The Notion MCP adapter is a scoped external knowledge source for user-selected pages and databases. Cloud providers receive only task-relevant context and are not the system of record.

Memory writes require provenance and should distinguish facts, preferences, observations, guesses, and proposed changes. Durable Notion writes require a preview and approval unless a narrow user-created rule explicitly allows them.

## Safety model

Safe and reversible actions can run automatically. Sending, publishing, calling, paying, deleting, changing security or account settings, sharing sensitive information, and other consequential actions require fresh approval. Passwords, PINs, patterns, and one-time codes are never entered by Jarvis. Sensitive screens pause observation and action.

The full Android behavior contract is maintained in [Mobile Control Behaviour](docs/MOBILE_CONTROL.md). The product goals and milestone priorities are maintained in [Product Vision](docs/PRODUCT_VISION.md).
