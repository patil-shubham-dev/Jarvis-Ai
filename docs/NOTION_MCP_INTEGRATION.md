# Notion MCP Integration

Status: implemented backend integration boundary
Last updated: 2026-12-15

## Purpose

Notion is Jarvis's user-managed external knowledge base. It complements encrypted local memory; it does not replace it and it is not a general-purpose cloud dump of every conversation.

## Access model

The user explicitly connects a Notion MCP server and selects the pages or databases Jarvis may use. Access is deny-by-default. Each tool call carries the selected workspace scope, operation type, and sensitivity context.

Supported operation classes:

- Read a page or database entry.
- Search within the approved scope.
- Prepare a proposed page or property update.
- Apply an approved update.
- Disconnect the integration and remove cached results.

Durable writes require a preview and user approval unless the user has separately enabled a narrowly scoped, reversible rule for a specific database. Jarvis must never create broad write access from a single conversational request.

## Memory synchronization

Local memory remains authoritative for private device context, short-lived task state, credentials metadata, and safety logs. Notion is authoritative only for the pages and databases the user has designated as knowledge sources.

Each synchronized item should record:

- Notion page or database identifier.
- Source URL when available.
- Local memory category.
- Last-read or last-written timestamp.
- Content hash or revision marker.
- Sensitivity and access scope.
- Whether the item is a fact, preference, task, note, or proposed change.

Conflicts must be surfaced. Jarvis should show the local and Notion versions and ask which one to keep instead of silently overwriting either source.

## Privacy rules

- Do not send the full Notion workspace to an AI provider.
- Retrieve only the pages relevant to the current command.
- Redact secrets, tokens, passwords, payment data, and private message bodies before provider calls.
- Do not place raw Instagram messages into Notion unless the user explicitly asks.
- Keep MCP credentials in encrypted storage and never include them in prompts, logs, screenshots, or task history.
- Record connector failures without recording sensitive payloads.

## Required implementation shape

The integration is an adapter behind a `KnowledgeSource` interface rather than hard-coded into the planner. The backend now supports a configurable Streamable HTTP MCP caller with bearer authorization, scoped page/database arguments, configurable tool names, and typed `KnowledgeItem` results. The planner decides whether a read is needed; the policy layer decides whether a write may proceed.

The first useful milestone is read-only search and retrieval for user profile, company, products, FAQs, and response preferences. The backend exposes `/api/knowledge/notion/status` and `/api/knowledge/notion/search`, and approved results can enter orchestrator context. The second milestone adds previewed updates. Automatic synchronization and unrestricted writes are not part of the first release.
