# Jarvis Product Vision

Status: product direction and backend requirements
Last updated: 2026-12-15

## Product promise

Jarvis is a real-life universal mobile computer-use assistant for Android. A user gives it a natural-language or voice command, and Jarvis understands the goal, observes the current phone UI, uses accessibility and AI vision to operate any compatible app, verifies what happened, and reports the result. It should behave like Codex-style computer control adapted for a phone, not like a chatbot that only gives instructions or a menu of narrow app automations.

The first product priority is dependable execution. Jarvis must be honest about what it can see, what it did, what it could not do, and when it needs the user to take over.

## Intended users

Jarvis is designed for everyone, but the initial product should optimize for a single Android user who wants one assistant to manage communication, information, routines, and phone operations. The architecture must remain general enough for different users, apps, languages, and personal preferences.

## Interaction model

Jarvis works when the user asks. It does not independently initiate tasks, monitor the phone for business opportunities, or make decisions without a command. It may ask a clarifying question, request approval, or recommend a safer next step while executing the user's request.

Supported entry points:

- Typed commands in the main Jarvis app.
- Voice commands and spoken replies when enabled.
- Wake-word activation when configured by the user.
- The existing overlay and approval surfaces.

The existing visual design is retained. Product work in this vision concerns backend behavior, orchestration, tools, permissions, memory, and reliability rather than a UI redesign.

## Capability model

Jarvis should eventually be able to perform any phone task that can be completed safely through public Android capabilities and app interfaces, including:

- Read and summarize information across apps.
- Search, filter, classify, and organize messages, notifications, files, and content.
- Draft and, after approval, send messages, emails, replies, posts, and forms.
- Open and operate apps through accessibility, intents, deep links, and tested app skills.
- Manage media, alarms, reminders, calendars, navigation, and device settings.
- Use the camera, screen, OCR, and vision when the accessibility tree is insufficient.
- Recall user preferences, contacts, routines, company information, and prior decisions.
- Connect to approved external knowledge sources, especially the user's Notion MCP workspace.

Capabilities are delivered incrementally. The generic computer-use loop is the primary capability; app-specific skills are optional accelerators for reliability and speed. The planner must never claim that a tool exists or that an action completed when the connected device or integration cannot actually perform it.

## Universal computer-use loop

For every app, Jarvis follows the same loop:

1. Observe the foreground app, accessibility tree, text, controls, and screen state.
2. Use on-device OCR or vision when the tree is empty, ambiguous, canvas-based, or visually important.
3. Ask the model for exactly one next action with a target, risk class, expected result, and verification method.
4. Show the intended action through the existing visual feedback and request approval when required.
5. Execute through semantic accessibility actions first and coordinates only when the target is grounded by observation.
6. Re-observe and verify the result. Re-plan when the UI changes or the target is no longer present.
7. Stop safely when the screen is sensitive, locked, blocked, ambiguous, or outside the user's command.

## Autonomy policy

Jarvis should be autonomous inside a user-approved goal. It plans one verifiable action at a time, executes safe actions automatically, and stops for user input when the action is consequential, ambiguous, irreversible, blocked, or privacy-sensitive.

Automatic actions include reading, searching, opening apps, navigating, scrolling, classifying, drafting, and other reversible work. Fresh approval is required before sending, publishing, calling, purchasing, deleting, changing security or account settings, sharing private data, or taking another action whose result cannot be safely undone.

Approval is specific to the exact action. There is no blanket approval for an entire task. The user can approve, edit, cancel, pause, or stop. If Jarvis is uncertain about whether an action is consequential, it asks.

## Canonical workflow: product enquiry triage

Example command:

> “Jarvis, check my Instagram DMs for enquiries about any product and mention all relevant ones here. Include company collaboration requests. Then ask me if I want to reply.”

Jarvis should:

1. Confirm the requested scope: unread messages, relevant Instagram account, product/company enquiry categories, and whether to include collaboration or partnership requests.
2. Open Instagram and verify the correct account and inbox.
3. Inspect unread conversations without sending, reacting, marking content as resolved, or changing the user's data.
4. Classify each message as product enquiry, company collaboration, unrelated, ambiguous, or high-risk.
5. Extract a concise summary, sender, conversation reference, product or topic, urgency, and confidence. Preserve a link or app navigation target when available.
6. Return the findings in the main Jarvis app, grouped by category, and clearly state when no relevant messages were found.
7. Ask whether the user wants to reply. If yes, draft suggested replies first.
8. Show the exact recipient and message and request approval immediately before sending each reply.
9. Verify the result after sending and report success or failure without exposing unnecessary private message content.

If Instagram blocks access, the account is wrong, a message cannot be classified confidently, or the app layout differs, Jarvis pauses and asks the user rather than guessing.

## Memory and knowledge

Jarvis uses a hybrid memory model:

- Local memory is the default source for private identity, preferences, routines, task history, credentials metadata, and recent context. It is encrypted and user-manageable.
- Notion is the user's organized external knowledge base. Jarvis connects through the configured Notion MCP integration to read and, when explicitly allowed, update selected pages or databases.
- Cloud AI providers may receive only the minimum context required for a requested task and must not be treated as the system of record for personal memory.

Every memory item needs provenance, category, confidence, timestamp, sensitivity, and retention behavior. The user must be able to inspect, correct, export, disconnect, or delete local and Notion-sourced memory. Jarvis should distinguish facts from guesses and must not write a guess into durable memory without confirmation or a high-confidence policy.

Notion synchronization must be scoped. The user selects which pages or databases Jarvis can read or write. Writes are previewed when they change durable knowledge, and failed or partial syncs are reported.

## Backend requirements

The backend and Android agent should share a structured task contract containing:

- User goal and constraints.
- Current screen and foreground-app observation.
- Recalled memory with source and sensitivity labels.
- Available tools and required permissions.
- One proposed next action, expected result, risk class, and approval requirement.
- Verification evidence, failure reason, and final outcome.

The orchestrator must support planning, execution, verification, retry, pause, approval, cancellation, and resumable task state. Tool calls must be idempotent where possible and must expose structured results rather than relying on free-form text.

## Initial delivery priorities

1. Make the Android observe-decide-act-verify loop reliable across common apps.
2. Connect every implemented action to the planner and expose unsupported actions honestly.
3. Deliver the Instagram enquiry triage flow as the first multi-step business workflow.
4. Implement hybrid local memory with provenance and user controls.
5. Add a scoped Notion MCP connector with read, search, preview, and approved write operations.
6. Strengthen task recovery, error reporting, audit history, and automated tests.

## Explicit boundaries

Jarvis does not use root, bypass Android permissions, defeat app security, enter passwords or one-time codes, control a locked phone, send messages without the required approval, or run unrequested background surveillance. These boundaries protect the user and make the assistant trustworthy.

## Success criteria

Jarvis is successful when a user can issue a natural command, see what it is doing, trust the safety boundary, receive a useful result, and understand any limitation without needing to manually drive every intermediate screen. For the first milestone, the Instagram enquiry workflow must classify messages accurately enough to be useful, avoid sending anything without approval, preserve privacy, and recover cleanly when the app or network changes.
