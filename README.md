<div align="center">
  <img src="docs/assets/logo.png" alt="Jarvis AI Logo" width="120" height="120" style="border-radius: 20px;">
  <h1 align="center">Jarvis AI</h1>
  <p align="center">
    <em>A command-driven personal operating assistant for Android</em>
  </p>

  [![CI](https://github.com/patil-shubham-dev/Jarvis-Ai/actions/workflows/ci.yml/badge.svg)](https://github.com/patil-shubham-dev/Jarvis-Ai/actions/workflows/ci.yml)
  [![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
  [![Python 3.11+](https://img.shields.io/badge/python-3.11+-blue.svg)](backend/requirements.txt)
  [![Next.js](https://img.shields.io/badge/web-Next.js%2016-black)](frontend/package.json)
  [![Android](https://img.shields.io/badge/android-API%2026%2B-purple)](app/build.gradle.kts)
</div>

Jarvis AI is a command-driven Android assistant that plans phone actions, observes the screen, and gates individual steps through approval rules. It connects to the AI provider the user chooses; there is no account system and no hosted key vault.

- **Android app** — chat, voice, encrypted local memory, local and optional cloud vision, and approval-gated device automation. It calls provider APIs directly and does not need the backend.
- **Web app** — streaming chat over WebSocket and provider setup over REST.
- **Backend** — one gateway for eight built-in providers, OpenAI-shaped proxy endpoints, a ChromaDB memory API, a scoped Notion knowledge API, an optional Android bridge relay, and a local orchestrator used when no provider key is available.

The product direction is documented in [Product Vision](docs/PRODUCT_VISION.md). The scoped Notion MCP contract and its current read/search boundary are in [Notion MCP Integration](docs/NOTION_MCP_INTEGRATION.md).

**Status:** backend `4.1.0` · Android `4.0.0` (`minSdk 26`, `targetSdk 34`)

---

## Current capabilities

### Android app

- **Chat and sessions** — provider-direct SSE streaming, Room-backed sessions and message history, generated chat titles, and Markdown rendering.
- **Voice** — system speech recognition (`RecognizerIntent`) for dictation and optional Android TTS for spoken replies.
- **Device agent** — `PlannerAgent` runs an observe → decide → act → verify loop over the accessibility tree. It can launch apps, tap or click elements, scroll, swipe, and type. The `see_screen` tool can capture the screen and run on-device ML Kit OCR and image labelling when the tree is not enough.
- **Task skills** — dedicated WhatsApp messaging and Spotify playback skills, a read-only Instagram enquiry-triage skill, and a generic accessibility path for other apps.
- **System actions** — the planner can invoke `ActionEngine` operations for web search, volume and brightness, Wi-Fi/Bluetooth, DND, reminders, alarms, file sharing, back/home, and routine execution. These are thin wrappers with uneven verification; see [Current boundaries](#current-boundaries).
- **Safety** — `SafetyEngine` classifies each step before it runs; the planner can also force approval with the step's `requiresApproval` flag.
  - Actions classified as risky require a one-time **Approve / Edit / Cancel** decision.
  - The approval card appears in the overlay; if the overlay is unavailable, a notification is used; if neither can be shown, the task stops.
  - Sensitive screens (banking, passwords, PINs/OTPs, card forms) pause reads, captures, and typing until the user takes over.
  - A task stops after 15 steps, after 2 retries of the same action, or after 2 minutes without progress.
  - The task strip and overlay controls expose pause, resume, and stop; a visible screen border marks automated execution.
- **Privacy** — local-only task history with 7-day retention, opt-in screenshots (skipped on sensitive screens), per-task delete, and clear-all. Biometric lock and encrypted preferences are available.
- **Memory** — 16 app-private module directories, with saved content encrypted by an AES-GCM key in the Android Keystore. After assistant replies, a lightweight extraction pass writes preferences, social notes, and raw discoveries into the preferences, social-graph, and learning modules. Chat prompts include current device state and recent execution history.
- **Vision** — on-device ML Kit text recognition and image labelling; a custom `mobilenet_v3.tflite` labeler is used automatically if placed in the app assets.
- **Computer-use vision fallback** — when the accessibility tree is empty or too small, the planner requests local vision and, when a vision or provider key is available, cloud AI vision. Capture stays behind the sensitive-screen gate.
- **Provider setup** — key-prefix auto-detection, model fetching, connection testing, and encrypted key storage.
- **Command-driven phone work** — the agent can inspect and operate supported apps, summarize visible information, type into focused fields, and continue multi-step work until completion or a clear blocker.
- **Instagram enquiry triage** — a read-only skill opens Instagram, scans up to four visible inbox pages, filters product and company-enquiry keywords, and reports matches without sending, reacting, or changing message state. Reply drafting and sending are not part of this skill.

### Web app

- Streaming chat over WebSocket with token metrics and reconnect backoff/jitter.
- Provider detection, model listing, connection test, and BYOK configuration.
- Markdown rendering through `react-markdown`; raw HTML in messages is not rendered.
- Light/dark theme setting.
- Memory and timeline pages: the timeline renders plan/step/tool events from the WebSocket, and the memory views call `/api/memories`.

### Backend

- **Provider gateway** — OpenAI, Anthropic, Google Gemini, Groq, Mistral, OpenRouter, DeepSeek, and NVIDIA. Handles key detection, model listing with fallback models, connection tests, chat streaming, and embeddings.
- **Custom provider specs** — OpenAI, Anthropic, or Google protocol with a custom base URL, restricted to the exact proxy host allowlist (includes `localhost:11434` for local OpenAI-compatible servers).
- **Memory API** — ChromaDB-backed conversation memory with list, semantic search, and clear endpoints.
- **Scoped Notion knowledge** — optional Streamable HTTP MCP connector with page/database allowlists, `/api/knowledge/notion/status` and `/search`, and read-only retrieval into orchestrator context. Write previews exist in the adapter but are not exposed by an API.
- **Local orchestrator** — intent classification → plan → tool execution → memory write, plus approved Notion knowledge retrieval. A template fallback is used when no model key is configured. It powers the web timeline's plan/step/tool events.
- **Android bridge relay** — optional `/ws/android` WebSocket accepts token-authenticated device executors; `android_bridge` sends actions and awaits correlated results. Disabled unless `ANDROID_BRIDGE_TOKEN` is set, and `/api/health` exposes enabled state and device count.
- **WebSocket streaming** — `/ws/chat` and `/ws/stream`, with Pydantic-validated messages and size limits.

## Architecture

```
┌──────────────────────────────┐          ┌──────────────────────────────┐
│ Android app (Kotlin)         │          │ Web app (Next.js)            │
│ chat · voice · memory        │          │ chat · settings · timeline   │
│ accessibility · overlay      │          │                              │
└──────────────┬───────────────┘          └──────────────┬───────────────┘
               │ HTTPS + SSE                             │ WebSocket + REST
               ▼                                         ▼
        Provider APIs                           FastAPI backend
        (key stored on device)                  provider gateway · proxy
                                                ChromaDB · orchestrator
                                                Notion MCP · Android bridge
                                                        │ HTTPS
                                                        ▼
                                                 Provider APIs
```

The Android app and the backend are independent callers of the provider APIs. The backend now includes an optional token-authenticated `/ws/android` relay, but the Android app has no client for it yet, so the app still does not proxy through the backend. When configured, the backend also queries an optional Notion MCP server for scoped knowledge; the Android app has no direct Notion integration.

## Quick start

### Prerequisites

- Python 3.11+ for the backend
- Node.js 20.9+ for the web client (Next.js 16 requirement)
- JDK 17 and Android Studio for the Android app

### Backend

```bash
cd backend
python -m venv .venv
source .venv/bin/activate        # Windows: .venv\Scripts\activate
pip install -r requirements.txt
cp .env.example .env             # add at least one provider key, or use BYOK from the UI
uvicorn app.main:app --reload
```

The API runs at `http://localhost:8000`.

### Web client

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:3000`. The client expects the backend at `http://localhost:8000` and its WebSocket endpoint at `ws://localhost:8000/ws/chat`. Set `NEXT_PUBLIC_API_URL` if the REST API lives elsewhere; the WebSocket URL is currently fixed in `frontend/hooks/useWebSocket.ts`.

In **Settings → API Key**, paste a provider key. The client detects the provider, fetches models, and stores the key in `sessionStorage` only.

### Android app

Open the repository root in Android Studio (the Gradle root contains `settings.gradle.kts`), sync, and run on a device or emulator.

In the app:

1. Open **Settings** and paste a provider API key.
2. Fetch models, test the connection, and save.
3. Enable **Overlay** and **Accessibility** for device automation.

The Android app works without running the backend.

## Providers

| Provider | Backend gateway | Android app |
|----------|:---------------:|:-----------:|
| OpenAI, Anthropic, Google Gemini, Groq, Mistral, OpenRouter, DeepSeek, NVIDIA | Yes | Yes |
| Together AI, SambaNova, Perplexity, DeepInfra | — | Yes |
| Ollama or another local OpenAI-compatible server | Yes, through `/api/proxy/*` when the host is allowlisted | No custom base-URL field |

The backend's custom provider fields are available through `/api/proxy/*`; they are not exposed in the web settings screen.

## Configuration

Copy `backend/.env.example` to `backend/.env`:

| Variable | Description | Default |
|----------|-------------|---------|
| `OPENAI_API_KEY` | OpenAI key (primary) | — |
| `ANTHROPIC_API_KEY` | Anthropic key | — |
| `GOOGLE_API_KEY` | Google Gemini key | — |
| `GROQ_API_KEY` | Groq key | — |
| `MISTRAL_API_KEY` | Mistral key | — |
| `OPENROUTER_API_KEY` | OpenRouter key | — |
| `DEEPSEEK_API_KEY` | DeepSeek key | — |
| `NVIDIA_API_KEY` | NVIDIA key | — |
| `HOST` | Server bind address | `127.0.0.1` |
| `PORT` | Server port | `8000` |
| `DEBUG` | Enable hot reload | `false` |
| `LOG_LEVEL` | Logging verbosity | `INFO` |
| `CORS_ORIGINS` | Allowed browser origins, comma separated | `localhost:3000` and `localhost:8000` variants |
| `CHROMA_PERSIST_DIR` | ChromaDB persistence directory | `./chroma_db` |
| `NOTION_MCP_ENDPOINT` | Streamable HTTP MCP endpoint | — |
| `NOTION_MCP_TOKEN` | Bearer token for the MCP server | — |
| `NOTION_MCP_PAGE_IDS` | Comma-separated approved Notion page IDs | — |
| `NOTION_MCP_DATABASE_IDS` | Comma-separated approved Notion database IDs | — |
| `NOTION_MCP_ALLOW_WRITES` | Allow write previews in the adapter (no write API is exposed) | `false` |
| `NOTION_MCP_SEARCH_TOOL` | MCP tool used for scoped search | `notion-search` |
| `NOTION_MCP_GET_TOOL` | MCP tool used for page retrieval | `notion-fetch` |
| `NOTION_MCP_PREVIEW_WRITE_TOOL` | MCP tool used for write previews | `notion-preview-write` |
| `ANDROID_BRIDGE_TOKEN` | Shared token for `/ws/android` registration; bridge is disabled when empty | — |

Provider keys are resolved per request: a key supplied by the client takes precedence, then the environment keys in this order: OpenAI, Anthropic, Google, Groq, Mistral, OpenRouter, DeepSeek, NVIDIA.

## API endpoints

| Method | Path | Description |
|--------|------|-------------|
| GET | `/` | Server info and supported provider IDs |
| GET | `/api/health` | Health check, including Android bridge state |
| GET | `/api/memories?query=&limit=` | List or semantically search stored memories |
| DELETE | `/api/memories` | Clear stored memories |
| GET | `/api/knowledge/notion/status` | Notion connector status |
| GET | `/api/knowledge/notion/search?query=&limit=` | Search the approved Notion scope |
| GET | `/api/providers` | Provider descriptors and supported custom protocols |
| POST | `/api/providers/detect` | Detect a provider from an API key |
| POST | `/api/providers/models` | List remote models, with a fallback list |
| POST | `/api/proxy/test` | Test a provider connection |
| POST | `/api/proxy/chat` | Chat completion |
| POST | `/api/proxy/embeddings` | Embedding request |
| WS | `/ws/chat` | Streaming chat; echoes the user message |
| WS | `/ws/stream` | Same stream without the user-message echo |
| WS | `/ws/android` | Authenticated Android executor registration and action relay |

Interactive API docs are available at `http://localhost:8000/docs` while the backend is running.

## Testing and CI

```bash
# Backend unit tests
cd backend
pytest tests/unit/ -v
ruff check app/ tests/

# End-to-end WebSocket test (requires the backend running on :8000)
pytest tests/e2e_test_streaming.py -v

# Frontend
cd frontend
npm run lint
npm run typecheck

# Android JVM unit tests and debug build
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Android JVM tests cover the safety engine, approval gate, sensitive-screen detector, task limits, and task-strip state mapping.

CI is configured to build the Android debug APK, lint and type-check the web client, and run Ruff plus backend unit tests. Android unit tests are not currently part of CI. The web job currently pins Node 18, below Next.js 16's Node 20.9+ requirement; use Node 20.9+ locally.

## Security and privacy

- **BYOK storage** — the web client keeps keys in `sessionStorage`, not `localStorage`. The Android app uses `EncryptedSharedPreferences` with an Android Keystore AES-256 key. The backend accepts a key per request and does not persist it.
- **Scoped Notion access** — the connector is deny-by-default unless page/database IDs are configured; results are filtered to that scope, and write previews are disabled unless `NOTION_MCP_ALLOW_WRITES` is set. No write endpoint is exposed.
- **Proxy SSRF protection** — custom proxy URLs must use `http` or `https`, have no credentials, query, or fragment, and match an exact hostname/port allowlist. Add new hosts in `backend/app/config.py`.
- **Android bridge authentication** — `/ws/android` is disabled when `ANDROID_BRIDGE_TOKEN` is empty and rejects registration unless the supplied token matches; `/api/health` reports only enabled state and device count.
- **Input limits** — HTTP request bodies are limited to 1 MB when `Content-Length` is present, and WebSocket messages are limited to 64 KB. WebSocket payloads are validated with Pydantic.
- **XSS protection** — assistant messages are rendered by `react-markdown` without raw HTML, and its default URL transform filters unsafe link and image targets.
- **Android safety gates** — one-time approvals for individual steps, sensitive-screen pauses, task limits, and a visible execution overlay. Stored routines execute their steps directly; review routines before running them. Automation uses standard Android capabilities only: the accessibility service (including its screenshot API), the overlay permission, and normal app permissions.
- **Local history** — task history is stored in the app's private Room database, retained for 7 days, and screenshots are opt-in.

Accessibility automation can read screen content and operate other apps. Review each approval request, and avoid enabling it on devices where you cannot supervise the result.

## Current boundaries

These are known limits of the current code, not roadmap promises:

- **System actions are unevenly verified.** The planner can reach the `ActionEngine` operations listed above, but several are thin wrappers: brightness, Wi-Fi, and Bluetooth open Settings or use `SettingsAgent`; navigation only handles Instagram reels; reminders and alarms require epoch-millisecond timestamps; and `SystemActionSkill` always reports verification as true. Treat these as convenience actions, not unattended guarantees.
- **Routine execution bypasses per-step approval.** `SafetyEngine` allows the `routine` tool, and `RoutineEngine` executes stored `ActionEngine` steps directly. A routine can therefore perform actions that would otherwise need approval. Only run routines you created and reviewed.
- **Semantic memory has no active write path.** `SemanticMemoryStore` is read during chat and is encrypted, but its write methods (`addMemory`, `savePreference`) have no callers outside the class; the active memory writes come from the lightweight extractor into the JSON modules. `VectorMemoryStore` has lexical fallback, but its `MemoryAgent` is not currently called.
- **Wake word is not user-configurable.** A Porcupine-powered `JarvisBackgroundService` and the dependency exist, but Settings has no field for a Picovoice key or the voice-intelligence flag. The service only starts at boot when both values were already stored.
- **Voice is Android-only.** The web client has a microphone control but no browser speech-recognition implementation.
- **Android bridge relay has no Android client yet.** The backend exposes `/ws/android` and `android_bridge` can relay actions when a device registers, but the Android app does not connect to it yet. With no token the tool returns `disabled`; with a token but no connected executor it returns `unavailable`.
- **Notion MCP is optional and read-only through the API.** The connector is disconnected unless `NOTION_MCP_ENDPOINT` and `NOTION_MCP_TOKEN` are set. Status/search endpoints and orchestrator retrieval are wired; the adapter can prepare write previews, but no write route or UI exists, and previews are disabled by default.
- **Backend memory is tied to orchestrator mode.** Direct BYOK streaming does not write conversations to ChromaDB or use orchestrator Notion retrieval. The memory API reflects what the local orchestrator has stored; the Notion search endpoint queries the configured MCP server directly.
- **Instagram triage is read-only and heuristic.** It scans at most four visible pages, filters keyword matches, and cannot prove that the account or inbox is correct or that every message was seen. It never sends or changes anything; reply drafting and sending are not implemented as part of the workflow.
- **Automation requires an unlocked screen** and manual accessibility and overlay consent. Screenshot-based vision uses the accessibility screenshot API, so it needs Android 11 (API 30) or newer even though the app supports API 26+. There is no root, ADB, Shizuku, lock-screen control, or unattended scheduling.
- **Some web pages are read-only views.** The memory and timeline pages consume backend data; they do not provide editing or task controls. The memory views call `/api/memories` on the web origin, and no Next.js rewrite is configured, so local use needs a same-origin proxy.

## Project structure

```
├── backend/                  # FastAPI service
│   ├── app/
│   │   ├── agents/           # Orchestrator, conversation, planner, memory
│   │   ├── database/         # ChromaDB vector store
│   │   ├── device_bridge.py  # Authenticated Android action relay
│   │   ├── knowledge/        # KnowledgeSource contract and Notion MCP adapter
│   │   ├── models/           # Pydantic models and task contract
│   │   ├── providers/        # Gateway, protocol adapters, catalog
│   │   ├── routes/           # Provider, proxy, and knowledge routes
│   │   ├── tools/            # web_search, code_exec, android_bridge
│   │   ├── config.py         # App, CORS, proxy allowlist, Notion, and bridge config
│   │   └── main.py           # FastAPI app and WebSocket endpoints
│   └── tests/                # Unit and end-to-end tests
├── frontend/                 # Next.js web client
│   ├── app/                  # Chat, memory, timeline, settings pages
│   ├── components/           # UI components
│   └── hooks/                # WebSocket context and hook
├── app/                      # Native Android app (Kotlin)
│   └── src/
│       ├── main/java/        # Agents, skills, services, UI, data layer
│       └── test/java/        # JVM tests for safety and task state
├── docs/                     # Behaviour, architecture, and setup guides
├── .github/                  # CI, issue templates, PR template
└── gradle/                   # Gradle wrapper and version catalog
```

## Documentation

- [Product Vision](docs/PRODUCT_VISION.md) — product direction, interaction model, and milestone priorities.
- [Mobile Control Behaviour](docs/MOBILE_CONTROL.md) — design spec for Android control, approvals, privacy, and task limits; some planned actions are not wired to the planner yet.
- [Notion MCP Integration](docs/NOTION_MCP_INTEGRATION.md) — scoped connector contract, least-privilege access, and write-preview rules.
- [Setup Guide](docs/SETUP_GUIDE.md) — installation and permission walkthroughs; its voice-intelligence and screen-capture steps predate the current app.
- [Technical Architecture](docs/TECHNICAL_ARCHITECTURE.md) — implementation architecture notes; some code sketches predate the current provider gateway.
- [Changelog](CHANGELOG.md) — release history, including the v4.0 cleanup of unused legacy classes.
- [Security Policy](SECURITY.md) and [Support](SUPPORT.md)

## License

This project is licensed under the MIT License — see [LICENSE](LICENSE) for details.
