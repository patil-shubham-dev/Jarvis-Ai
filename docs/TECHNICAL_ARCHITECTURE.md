# JARVIS AI — Technical Architecture

This document provides the implementation architecture for Jarvis AI. The product behavior and milestone priorities are defined in [Product Vision](PRODUCT_VISION.md); this document describes how the Android execution engine, cognitive services, memory, and integrations should support that behavior.

---

## Architecture Overview

Jarvis operates on a **four-layer architecture**:

```
┌─────────────────────────────────────────────────────────┐
│  Layer C: User Interface (Activities, Adapters, Layouts)│
├─────────────────────────────────────────────────────────┤
│  Layer B: Intelligence (Agents, LLM Clients, Memory)    │
├─────────────────────────────────────────────────────────┤
│  Layer A: Data (Room DB, Encrypted Prefs, JSON Storage) │
├─────────────────────────────────────────────────────────┤
│  Layer D: Automation (Accessibility Service, Intents)   │
└─────────────────────────────────────────────────────────┘
```

---

## Layer A: Data Management

### Room Database

Stores chat messages and sessions with efficient queries:

```kotlin
@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val role: MessageRole,
    val content: String,
    val timestamp: Long = System.currentTimeMillis()
)
```

### Encrypted Shared Preferences

Stores sensitive data using Android's EncryptedSharedPreferences:

```kotlin
object SecurePrefs {
    fun saveApiKey(context: Context, key: String) {
        val encryptedPrefs = EncryptedSharedPreferences.create(
            context, "jarvis_secure", 
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        encryptedPrefs.edit().putString("api_key", key).apply()
    }
}
```

### JSON Memory Modules

Sixteen modules stored as JSON files in app-specific storage:

```
/data/data/com.jarvisai.app/files/jarvis_memory/
├── CORE_IDENTITY.json
├── SOCIAL_GRAPH.json
├── BEHAVIORAL_INTELLIGENCE.json
├── KNOWLEDGE_BASE.json
├── MEMORY_TIMELINE.json
├── PREFERENCES_ENGINE.json
├── LIFE_OPERATIONS.json
├── COMMUNICATIONS.json
├── DIGITAL_FOOTPRINT.json
├── DECISION_ENGINE.json
├── HEALTH_PROFILE.json
├── FINANCIAL_SYSTEM.json
├── SECURITY_VAULT.json
├── LEARNING_ENGINE.json
├── CONTEXT_ENGINE.json
└── SYSTEM_LOGS.json
```

### Vector Memory Store

Embeddings are computed locally or via API and stored for semantic search:

```kotlin
class VectorMemoryStore @Inject constructor(
    private val llmClient: LlmClient,
    private val securePrefs: SecurePrefs
) {
    suspend fun store(text: String, module: String) {
        val embedding = llmClient.getEmbeddings(
            apiKey = securePrefs.getApiKey(),
            text = text,
            model = "text-embedding-3-small"
        )
        // Store embedding + metadata in local database
    }

    suspend fun search(query: String, limit: Int = 5): List<String> {
        val queryEmbedding = llmClient.getEmbeddings(
            apiKey = securePrefs.getApiKey(),
            text = query,
            model = "text-embedding-3-small"
        )
        // Compute cosine similarity and return top-k results
    }
}
```

---

## Layer B: Intelligence System

### Multi-Agent Orchestration

Three specialized agents work in concert:

#### PlannerAgent

Analyzes user intent and selects the appropriate action:

```kotlin
@Singleton
class PlannerAgent @Inject constructor(
    private val llmClient: LlmClient
) {
    fun getToolDefinitions(): JSONArray {
        return JSONArray().apply {
            put(JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "read_screen")
                    put("description", "Read the current screen content")
                })
            })
            put(JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "click_element")
                    put("description", "Click a UI element at coordinates")
                })
            })
            // ... more tools
        }
    }

    suspend fun processIntent(response: String): Map<String, Any>? {
        // Parse tool calls from LLM response
        // Execute tools autonomously
        // Return results
    }
}
```

#### MemoryAgent

Manages semantic recall and memory persistence:

```kotlin
@Singleton
class MemoryAgent @Inject constructor(
    private val memoryManager: MemoryManager,
    private val vectorMemoryStore: VectorMemoryStore
) {
    suspend fun recallSemanticContext(query: String): String {
        val snippets = vectorMemoryStore.search(query, limit = 5)
        return buildString {
            append("--- RECALLED MEMORIES ---\n")
            snippets.forEach { append("- $it\n") }
        }
    }

    suspend fun memorize(source: String, text: String, module: String) {
        vectorMemoryStore.store(text, module)
        memoryManager.saveToJson(module, "observation.json", mapOf(
            "source" to source,
            "text" to text,
            "timestamp" to System.currentTimeMillis()
        ))
    }
}
```

#### CommunicationAgent

Refines responses and manages the Jarvis persona:

```kotlin
@Singleton
class CommunicationAgent @Inject constructor() {
    fun buildSystemPrompt(recalledMemory: String, currentContext: String): String {
        return """
            Role: You are JARVIS, a high-intelligence personal OS.
            Objective: Manage a 16-module Persistent Memory System.
            Personality: Professional, sophisticated, minimalist, concise, and proactive.
            
            [MEMORY MODULES]
            CORE_IDENTITY, SOCIAL_GRAPH, BEHAVIORAL_INTELLIGENCE, ...
            
            [CONTEXT]
            Recalled Memory: $recalledMemory
            Device Context: $currentContext
        """.trimIndent()
    }
}
```

### LLM Client (Universal AI Provider Support)

Supports OpenAI, Anthropic, Groq, Mistral, and Nvidia:

```kotlin
@Singleton
class OpenAILlmClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val plannerAgent: PlannerAgent
) : LlmClient {
    override fun getCompletionStream(
        apiKey: String,
        prompt: String,
        systemContext: String,
        model: String
    ): Flow<String> = callbackFlow {
        val provider = ModelDetector.detect(apiKey)
        val url = "${provider.baseUrl}/chat/completions"
        
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemContext))
                put(JSONObject().put("role", "user").put("content", prompt))
            })
            put("tools", plannerAgent.getToolDefinitions())
            put("tool_choice", "auto")
        }
        
        // Stream response via EventSource
    }
}
```

### Model Detection

Auto-detects provider and available models:

```kotlin
object ModelDetector {
    fun detect(apiKey: String): ProviderInfo {
        return when {
            apiKey.startsWith("sk-") && apiKey.length > 40 -> {
                // OpenAI
                ProviderInfo(
                    provider = Provider.OPENAI,
                    baseUrl = "https://api.openai.com/v1",
                    models = listOf(
                        ModelInfo("gpt-4o", "GPT-4 Omni", 128000, true),
                        ModelInfo("gpt-4o-mini", "GPT-4 Mini", 128000, false)
                    )
                )
            }
            apiKey.startsWith("sk-ant-") -> {
                // Anthropic
                ProviderInfo(
                    provider = Provider.ANTHROPIC,
                    baseUrl = "https://api.anthropic.com",
                    models = listOf(
                        ModelInfo("claude-3-5-sonnet", "Claude 3.5 Sonnet", 200000, true)
                    )
                )
            }
            // ... more providers
        }
    }
}
```

### Backend Provider Gateway (Python)

The FastAPI backend owns provider behavior in `backend/app/providers/`.
Callers use gateway operations; the provider catalog itself is private.

```python
class ProviderGateway:
    def identify(self, api_key: str) -> str | None: ...
    def descriptors(self) -> list[ProviderDescriptor]: ...
    async def list_models(self, api_key: str) -> ModelList: ...
    async def stream_chat(self, api_key, model, messages) -> AsyncIterator[str]: ...
    async def complete_chat(self, api_key, model, messages) -> dict: ...
    async def test_connection(self, api_key) -> TestResult: ...
```

Three protocol adapters cover the wire formats in use: OpenAI-compatible
chat completions, Anthropic Messages, and Google `generateContent`. Each
adapter receives a resolved `ChatRequest`; adapters never read the catalog or
environment. The gateway also accepts a `ProviderSpec` for an API outside the
catalog, provided its base URL passes the exact hostname/port allowlist in
`app.config` and its extra headers pass validation.

`GET /api/providers` exposes portable descriptors (id, name, protocol, base
URL, auth shape, key pattern, default model) rather than the private catalog.
Model listing reports `source: "remote"` when the provider answered and
`source: "fallback"` when the catalog fallback was used. The Android client
still uses its local `ModelDetector`; the descriptors are the migration
surface for later clients.

---

## Layer C: User Interface

### MainActivity

Central hub for chat interactions:

```kotlin
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val viewModel: ChatViewModel by viewModels()
    private lateinit var adapter: ChatAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        observeMessages()
        setupInputHandling()
    }

    private fun setupUI() {
        binding.btnMenu.setOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
        startPulseAnimation()
        setupMemoryDashboard()
    }

    private fun setupInputHandling() {
        binding.btnSend.setOnClickListener {
            val message = binding.editMessage.text.toString().trim()
            if (message.isNotEmpty()) {
                viewModel.sendMessage(message)
                binding.editMessage.text.clear()
            }
        }
    }
}
```

### ChatAdapter

Renders messages with Markdown support:

```kotlin
class ChatAdapter : ListAdapter<ChatMessage, RecyclerView.ViewHolder>(ChatMessageDiffCallback()) {
    private var markwon: Markwon? = null

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is AssistantViewHolder -> {
                val message = getItem(position)
                // Hide tool-call JSON from user
                val displayContent = if (message.content.startsWith("{") && message.content.contains("tool_calls")) {
                    "Processing system actions..."
                } else {
                    message.content
                }
                markwon?.setMarkdown(holder.binding.textMessage, displayContent)
            }
        }
    }
}
```

### Theme System

Claude-inspired warm palette:

```xml
<!-- colors.xml -->
<color name="bg_main">#F7F5F0</color>
<color name="bg_surface">#FDFCFA</color>
<color name="jarvis_primary">#F86607</color>
<color name="jarvis_accent">#FF8425</color>
<color name="text_primary">#2C2C2C</color>
<color name="text_hint">#9A9490</color>
```

---

## Layer D: Device Automation

The agreed behaviour for mobile computer-use — autonomy and approval gates,
visual control indicators, privacy rules, human takeover, failure handling,
and v1 acceptance scenarios — is specified in
[MOBILE_CONTROL.md](MOBILE_CONTROL.md). The code sketches below describe the
current implementation.

### Safety, approval, and privacy gates

`SafetyEngine` classifies each planned action as safe to run or needing a
one-time decision. `PlannerAgent` sends the decision to `ApprovalGate`, which
suspends the loop until `JarvisOverlayService` presents an Approve / Edit /
Cancel card. The gate has no timeout and fails closed when the card cannot be
shown.

`SensitiveScreenDetector` runs before the screen tree is diffed or sent to the
model. Banking, payment, password-manager, password-field, PIN, OTP, and card
screens pause the task. While such a screen is active, the accessibility
service refuses screenshots, taps, swipes, and typing, including inside
multi-step skills.

### Accessibility Service

Reads screen and executes device actions:

```kotlin
class JarvisAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Log screen changes
        // Capture foreground app
        // Detect UI elements
    }

    fun readScreen(): String {
        val rootNode = rootInActiveWindow ?: return ""
        return buildString {
            traverseNode(rootNode, this)
        }
    }

    fun clickElement(x: Int, y: Int) {
        performGlobalAction(GLOBAL_ACTION_CLICK)
    }
}
```

### Action Engine

Device automation follows an observe-decide-act-verify loop. The planner proposes one structured action at a time, the safety layer classifies it before execution, and the verification layer confirms the expected screen or state change. The Android app is the execution authority; the backend cannot claim to control the phone unless a real device bridge is connected.

The optional `/ws/android` bridge uses a configured bearer token, registers one device executor, correlates each action with a request ID, and fails closed on timeout or disconnect. The backend never reports a forwarded action as successful without a result from the phone.

## Hybrid memory and Notion MCP

Local encrypted memory is the default private store for personal context, recent task state, preferences, and safety history. Notion MCP is an optional, scoped knowledge source for user-selected pages and databases.

The integration should sit behind a `KnowledgeSource` interface and expose typed operations for search, retrieval, write preview, approved write, and disconnect. The adapter must enforce least-privilege page scopes, redact secrets, record provenance and revision markers, and surface conflicts rather than silently overwriting local or Notion data.

Cloud model requests receive only the minimum task-relevant context. Notion credentials and raw connector payloads must never enter prompts, screenshots, or ordinary task logs. Durable Notion writes require a preview and approval unless the user has configured a narrow reversible rule.

## Structured orchestration contract

Planner output must include the goal, current observation, selected tool, arguments, risk class, required permission, expected result, and verification method. Execution results must include success state, evidence, retry count, and a user-facing error code. This contract allows Android, backend, and future integrations to share the same task lifecycle without parsing free-form assistant prose.

The first end-to-end business workflow is Instagram enquiry triage: inspect unread DMs, classify product and company-collaboration enquiries, summarize them in Jarvis, draft replies on request, and require approval immediately before sending.

Executes autonomous actions:

```kotlin
@Singleton
class ActionEngine @Inject constructor(
    private val context: Context,
    private val accessibilityService: JarvisAccessibilityService
) {
    suspend fun executeAction(action: String, params: Map<String, String>): String {
        return when (action) {
            "open_app" -> openApp(params["package_name"] ?: "")
            "read_screen" -> accessibilityService.readScreen()
            "click_element" -> {
                val x = params["x"]?.toIntOrNull() ?: 0
                val y = params["y"]?.toIntOrNull() ?: 0
                accessibilityService.clickElement(x, y)
                "Clicked at ($x, $y)"
            }
            "send_message" -> sendMessage(params["app"] ?: "", params["message"] ?: "")
            "search_web" -> searchWeb(params["query"] ?: "")
            else -> "Unknown action: $action"
        }
    }

    private fun openApp(packageName: String): String {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        return if (intent != null) {
            context.startActivity(intent)
            "Opened $packageName"
        } else {
            "App not found: $packageName"
        }
    }
}
```

---

## Data Flow

### Chat Message Flow

```
User Input
    ↓
ChatViewModel.sendMessage()
    ↓
ChatRepository.listenToResponse()
    ↓
MemoryAgent.recallSemanticContext() ← Semantic Search
    ↓
CommunicationAgent.buildSystemPrompt()
    ↓
OpenAILlmClient.getCompletionStream() ← AI Generation with Tool Support
    ↓
PlannerAgent.processIntent() ← Tool Execution
    ↓
ChatAdapter displays response
    ↓
MemoryAgent.memorize() ← Memory Update
```

---

## Performance Optimizations

1. **Lazy Loading:** Memory modules are loaded on-demand.
2. **Vector Caching:** Embeddings are cached to avoid redundant API calls.
3. **Coroutine Dispatchers:** Heavy operations run on `Dispatchers.IO`.
4. **RecyclerView Optimization:** DiffUtil for efficient list updates.
5. **Streaming:** Token-by-token streaming for responsive UI.

---

## Security Considerations

1. **API Key Encryption:** All keys stored using EncryptedSharedPreferences.
2. **No External Logging:** Logs are only stored locally in SYSTEM_LOGS module.
3. **Biometric Protection:** Optional fingerprint/face unlock.
4. **Minimal Permissions:** Only requests necessary permissions.

---

## Extension Points

### Adding New Tools

Edit `PlannerAgent.kt` and add to `getToolDefinitions()`:

```kotlin
put(JSONObject().apply {
    put("type", "function")
    put("function", JSONObject().apply {
        put("name", "my_new_tool")
        put("description", "What this tool does")
        put("parameters", JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("param1", JSONObject().apply {
                    put("type", "string")
                    put("description", "First parameter")
                })
            })
        })
    })
})
```

Then handle in `ActionEngine.kt`.

### Adding New Memory Modules

Add a new JSON file in the memory directory and reference it in `MemoryAgent.kt`.

---

## Testing

```bash
./gradlew test                  # Unit tests
./gradlew connectedAndroidTest  # Instrumented tests
```

---

**This architecture prioritizes privacy, intelligence, and professional-grade device automation.**
