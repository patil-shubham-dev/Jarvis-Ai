"use client";

import { useState, useEffect, useRef, useCallback } from "react";
import { cn } from "@/lib/utils";
import {
  Key, Eye, EyeOff, Search, ChevronDown,
  RefreshCw, CheckCircle, AlertCircle, Zap, XCircle,
  Loader, Server, Shield, ArrowRight, Globe, Bot, Wifi,
} from "lucide-react";

const API_BASE = process.env.NEXT_PUBLIC_API_URL || "http://localhost:8000";

async function fetchBackendHealth(): Promise<boolean> {
  try {
    const resp = await fetch(`${API_BASE}/api/health`);
    return resp.ok;
  } catch {
    return false;
  }
}

interface ModelInfo { id: string; name: string; provider: string; }
interface ProviderInfo { id: string; name: string; }

type Step = "connect" | "key" | "ready";

// ─── Provider Identity (quiet monograms, no third-party branding assets) ───
const PROVIDER_BRANDING: Record<string, {
  mark: string;
  label: string;
  description: string;
}> = {
  openai:     { mark: "O", label: "OpenAI", description: "GPT-4o, GPT-4, o1 models" },
  anthropic:  { mark: "A", label: "Anthropic", description: "Claude Sonnet 4, Haiku 3" },
  google:     { mark: "G", label: "Google Gemini", description: "Gemini 2.0 Flash, 2.5 Pro" },
  groq:       { mark: "Q", label: "Groq", description: "Llama 3, Mixtral (fast)" },
  mistral:    { mark: "M", label: "Mistral", description: "Mistral Small, Medium" },
  openrouter: { mark: "R", label: "OpenRouter", description: "Multi-provider gateway" },
  deepseek:   { mark: "D", label: "DeepSeek", description: "DeepSeek Chat, Reasoner" },
  nvidia:     { mark: "N", label: "NVIDIA", description: "Llama 3.1, Mixtral on NIM" },
};

const STEP_META = [
  { id: "connect" as Step, label: "Server", icon: Server },
  { id: "key" as Step, label: "API Key", icon: Shield },
  { id: "ready" as Step, label: "Configured", icon: Bot },
];

// ─── Helpers ────────────────────────────────────────────────────
function autoSaveCreds(key: string, model: string, providerId: string) {
  try {
    sessionStorage.setItem("jarvis_api_key", key);
    sessionStorage.setItem("jarvis_model", model);
    sessionStorage.setItem("jarvis_provider", providerId);
  } catch {}
}

// ─── Props ──────────────────────────────────────────────────────
interface AIProviderCardProps {
  apiKey: string;
  detectedProvider: ProviderInfo | null;
  selectedModel: string;
  models: ModelInfo[];
  onApiKeyChange: (key: string) => void;
  onModelChange: (model: string) => void;
  onModelsFetched?: (models: ModelInfo[]) => void;
}

function ProviderMark({ providerId, size = "md" }: { providerId: string; size?: "sm" | "md" | "lg" }) {
  const meta = PROVIDER_BRANDING[providerId];
  const sizeClass =
    size === "lg" ? "h-12 w-12 text-base" : size === "sm" ? "h-7 w-7 text-[10px]" : "h-8 w-8 text-xs";
  return (
    <span
      aria-hidden="true"
      className={cn(
        "grid flex-shrink-0 place-items-center rounded-[7px] border border-line bg-card font-mono text-ink",
        sizeClass
      )}
    >
      {meta?.mark || "?"}
    </span>
  );
}

// ══════════════════════════════════════════════════════════════
// MAIN COMPONENT
// ══════════════════════════════════════════════════════════════
export function AIProviderCard({
  apiKey,
  detectedProvider,
  selectedModel,
  models,
  onApiKeyChange,
  onModelChange,
  onModelsFetched,
}: AIProviderCardProps) {
  // ─── State ────────────────────────────────────────────────
  const [showKey, setShowKey] = useState(false);
  const [showKeyInput, setShowKeyInput] = useState(false);
  const [detecting, setDetecting] = useState(false);
  const [detectError, setDetectError] = useState("");
  const [loadingModels, setLoadingModels] = useState(false);
  const [modelSearch, setModelSearch] = useState("");
  const [showModelDropdown, setShowModelDropdown] = useState(false);
  const [testStatus, setTestStatus] = useState<"idle" | "testing" | "success" | "error">("idle");
  const [testMessage, setTestMessage] = useState("");
  const [testElapsed, setTestElapsed] = useState(0);
  const [connectionStatus, setConnectionStatus] = useState<"disconnected" | "connecting" | "connected" | "error">("connecting");
  const [localModels, setLocalModels] = useState<ModelInfo[]>([]);

  const modelDropdownRef = useRef<HTMLDivElement>(null);
  const detectTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const effectiveModels = models.length > 0 ? models : localModels;
  const providerMeta = detectedProvider ? PROVIDER_BRANDING[detectedProvider.id] : null;
  const currentStep: Step =
    connectionStatus === "connected" && apiKey && detectedProvider
      ? "ready"
      : connectionStatus === "connected"
      ? "key"
      : "connect";

  // ─── Click outside to close dropdown ─────────────────────
  useEffect(() => {
    const h = (e: MouseEvent) => {
      if (modelDropdownRef.current && !modelDropdownRef.current.contains(e.target as Node)) {
        setShowModelDropdown(false);
      }
    };
    document.addEventListener("mousedown", h);
    return () => document.removeEventListener("mousedown", h);
  }, []);

  // ─── Connection check ────────────────────────────────────
  const checkConnection = useCallback(async () => {
    const ok = await fetchBackendHealth();
    setConnectionStatus(ok ? "connected" : "error");
  }, []);

  useEffect(() => {
    let cancelled = false;
    void fetchBackendHealth().then((ok) => {
      if (!cancelled) setConnectionStatus(ok ? "connected" : "error");
    });
    return () => {
      cancelled = true;
    };
  }, []);

  // ─── Fetch models from backend ───────────────────────────
  const fetchModels = useCallback(async (key: string, provider: string) => {
    setLoadingModels(true);
    try {
      const resp = await fetch(`${API_BASE}/api/providers/models`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ api_key: key, provider }),
      });
      if (!resp.ok) throw new Error(`Server error (${resp.status})`);
      const data = await resp.json();
      const fetched: ModelInfo[] = data.models || [];
      setLocalModels(fetched);
      if (onModelsFetched) onModelsFetched(fetched);
      if (fetched.length > 0) onModelChange(fetched[0].id);
      return fetched;
    } catch { return []; }
    finally { setLoadingModels(false); }
  }, [onModelChange, onModelsFetched]);

  // ─── Detect provider from API key ────────────────────────
  const detectProvider = useCallback(async (key: string) => {
    setDetectError("");
    if (!key || key.length < 10) { onApiKeyChange(key); return; }
    setDetecting(true);
    try {
      const resp = await fetch(`${API_BASE}/api/providers/detect`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ api_key: key }),
      });
      if (!resp.ok) throw new Error(`Server error (${resp.status})`);
      const data = await resp.json();
      if (data.provider) {
        onApiKeyChange(key);
        const fetched = await fetchModels(key, data.provider);
        autoSaveCreds(key, fetched.length > 0 ? fetched[0].id : selectedModel, data.provider);
      } else {
        setDetectError(data.error || "Provider not recognized");
      }
    } catch (e) {
      setDetectError(e instanceof Error ? e.message : "Connection failed");
    } finally { setDetecting(false); }
  }, [fetchModels, onApiKeyChange, selectedModel]);

  // ─── Key input handler (debounced) ───────────────────────
  const handleKeyChange = (val: string) => {
    if (detectTimerRef.current) clearTimeout(detectTimerRef.current);
    setDetectError("");
    setTestStatus("idle");
    onApiKeyChange(val);
    if (val.length > 10) {
      detectTimerRef.current = setTimeout(() => detectProvider(val), 500);
    }
  };

  // ─── Connection test ─────────────────────────────────────
  const testConnection = async () => {
    if (!apiKey) {
      setTestStatus("error");
      setTestMessage("Enter an API key first");
      return;
    }
    setTestStatus("testing");
    setTestMessage("");
    setTestElapsed(0);

    const startTime = Date.now();
    const timer = setInterval(() => setTestElapsed(Math.floor((Date.now() - startTime) / 1000)), 200);

    try {
      const resp = await fetch(`${API_BASE}/api/proxy/test`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ api_key: apiKey }),
      });
      const text = await resp.text();
      let data;
      try { data = JSON.parse(text); } catch { throw new Error(`Server (${resp.status})`); }
      if (!resp.ok) throw new Error(data.error || data.detail || `Error ${resp.status}`);
      if (data.success === false) {
        setTestStatus("error");
        setTestMessage(data.error || "Connection failed");
      } else {
        autoSaveCreds(apiKey, selectedModel, detectedProvider?.id || data.provider || "");
        setTestStatus("success");
        setTestMessage(data.response?.slice(0, 300) || "Connected");
      }
    } catch (e) {
      setTestStatus("error");
      setTestMessage(e instanceof Error ? e.message : "Request failed");
    } finally { clearInterval(timer); }
  };

  // ─── Derived values ──────────────────────────────────────
  const filteredModels = effectiveModels.filter(
    (m) => m.id.toLowerCase().includes(modelSearch.toLowerCase()) ||
          m.name.toLowerCase().includes(modelSearch.toLowerCase())
  );

  // ══════════════════════════════════════════════════════════
  // STEP 1: BACKEND CONNECTION
  // ══════════════════════════════════════════════════════════
  const renderConnectionStep = () => (
    <div className="p-6 sm:p-8">
      <div className="mb-6 flex flex-col items-center text-center">
        <div
          className={cn(
            "mb-4 grid h-16 w-16 place-items-center rounded-[10px] border bg-paper",
            connectionStatus === "connected"
              ? "border-good/40"
              : connectionStatus === "error"
              ? "border-bad/40"
              : "border-line"
          )}
        >
          {connectionStatus === "connected" ? (
            <Server className="h-7 w-7 text-good" aria-hidden="true" />
          ) : connectionStatus === "connecting" ? (
            <Loader className="h-7 w-7 text-hint" aria-hidden="true" />
          ) : (
            <Server className="h-7 w-7 text-bad" aria-hidden="true" />
          )}
        </div>

        <h3 className="mb-1 font-serif text-xl text-ink">
          {connectionStatus === "connected" ? "Backend connected" :
           connectionStatus === "connecting" ? "Connecting…" :
           connectionStatus === "error" ? "Connection failed" : "Not connected"}
        </h3>
        <p className="max-w-xs text-sm leading-relaxed text-sub">
          {connectionStatus === "connected"
            ? `Server at ${API_BASE} is online and ready`
            : connectionStatus === "connecting"
            ? "Checking server availability…"
            : "Start the backend server to continue"}
        </p>

        {connectionStatus === "error" && (
          <div className="mt-4">
            <button
              onClick={() => { setConnectionStatus("connecting"); void checkConnection(); }}
              className="inline-flex min-h-12 items-center gap-2 rounded-[7px] bg-ink px-5 text-sm font-medium text-paper transition-opacity hover:opacity-90"
            >
              <RefreshCw className="h-4 w-4" aria-hidden="true" />
              Retry connection
            </button>
          </div>
        )}
      </div>

      {/* URL indicator */}
      <div className="flex items-center justify-between gap-3 rounded-[7px] border border-line bg-paper px-3 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          <Globe className="h-4 w-4 flex-shrink-0 text-hint" aria-hidden="true" />
          <span className="truncate font-mono text-xs text-sub">{API_BASE}</span>
        </div>
        <div className="flex flex-shrink-0 items-center gap-1.5">
          <span
            className={cn(
              "h-2 w-2 rounded-full",
              connectionStatus === "connected" ? "bg-good" : "bg-line"
            )}
            aria-hidden="true"
          />
          <span className="font-mono text-[10px] text-sub">
            {connectionStatus === "connected" ? "Online" : "Offline"}
          </span>
        </div>
      </div>

      {connectionStatus === "connected" && (
        <div className="mt-6">
          <button
            onClick={() => setShowKeyInput(true)}
            className="flex min-h-12 w-full items-center justify-center gap-2 rounded-[7px] bg-ink px-4 text-sm font-medium text-paper transition-opacity hover:opacity-90"
          >
            <Key className="h-4 w-4" aria-hidden="true" />
            Configure API key
            <ArrowRight className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      )}
    </div>
  );

  // ══════════════════════════════════════════════════════════
  // STEP 2: API KEY INPUT
  // ══════════════════════════════════════════════════════════
  const renderKeyStep = () => (
    <div className="p-6 sm:p-8">
      {/* Header */}
      <div className="mb-6">
        <h3 className="mb-1 text-lg font-semibold text-ink">Add your API key</h3>
        <p className="text-sm leading-relaxed text-sub">
          Paste your key below. It is auto-detected and stored for this session.
        </p>
      </div>

      {/* Provider showcase grid */}
      <div className="mb-5 grid grid-cols-2 gap-2 sm:grid-cols-4">
        {Object.entries(PROVIDER_BRANDING).map(([id, meta]) => {
          const isActive = detectedProvider?.id === id;
          return (
            <button
              key={id}
              type="button"
              onClick={() => {
                setShowKeyInput(true);
                setTimeout(() => document.getElementById("api-key-input")?.focus(), 0);
              }}
              aria-pressed={isActive}
              className={cn(
                "relative flex min-h-12 flex-col items-center gap-1.5 rounded-[7px] border p-3 text-center transition-colors",
                isActive
                  ? "border-ink bg-card"
                  : "border-line bg-paper hover:bg-card"
              )}
            >
              <ProviderMark providerId={id} size="sm" />
              <span className={cn("text-[11px] font-medium leading-tight", isActive ? "text-ink" : "text-sub")}>
                {meta.label}
              </span>
              {isActive && (
                <CheckCircle className="absolute right-1.5 top-1.5 h-3.5 w-3.5 text-good" aria-hidden="true" />
              )}
            </button>
          );
        })}
      </div>

      {/* Key input area */}
      {(showKeyInput || apiKey.length > 0) && (
        <div>
          <div className="relative mb-4">
            <Key className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-hint" aria-hidden="true" />
            <input
              id="api-key-input"
              type={showKey ? "text" : "password"}
              value={apiKey}
              onChange={(e) => handleKeyChange(e.target.value)}
              placeholder="sk-... / sk-ant-... / AIza..."
              aria-label="API key"
              disabled={connectionStatus === "error"}
              autoFocus
              className={cn(
                "min-h-12 w-full rounded-[7px] border bg-paper pl-10 pr-12 font-mono text-sm text-ink placeholder:text-hint disabled:cursor-not-allowed disabled:opacity-60",
                connectionStatus === "error" ? "border-bad/50" : "border-line"
              )}
            />

            <div className="absolute right-1 top-1/2 flex -translate-y-1/2 items-center">
              {detecting ? (
                <span className="grid h-10 w-10 place-items-center">
                  <RefreshCw className="h-4 w-4 text-hint" aria-hidden="true" />
                  <span className="sr-only">Detecting provider</span>
                </span>
              ) : (
                <button
                  type="button"
                  onClick={() => setShowKey(!showKey)}
                  aria-label={showKey ? "Hide API key" : "Show API key"}
                  className="grid h-10 w-10 place-items-center rounded-[7px] text-sub transition-colors hover:bg-card hover:text-ink"
                >
                  {showKey ? <EyeOff className="h-4 w-4" aria-hidden="true" /> : <Eye className="h-4 w-4" aria-hidden="true" />}
                </button>
              )}
            </div>
          </div>

          {detectError && (
            <div role="alert" className="mb-4 flex items-start gap-2 text-xs text-bad">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 flex-shrink-0" aria-hidden="true" />
              <span>{detectError}</span>
            </div>
          )}
        </div>
      )}

      {/* No key entered state */}
      {!showKeyInput && apiKey.length === 0 && (
        <div className="py-4 text-center">
          <p className="mb-3 text-xs text-sub">Tap a provider above or paste your key to get started</p>
          <button
            type="button"
            onClick={() => setShowKeyInput(true)}
            className="min-h-10 rounded-[7px] border border-line bg-paper px-3 text-xs font-medium text-ink transition-colors hover:bg-card"
          >
            I have an API key
          </button>
        </div>
      )}
    </div>
  );

  // ══════════════════════════════════════════════════════════
  // STEP 3: READY — Model Selector + Test
  // ══════════════════════════════════════════════════════════
  const renderReadyStep = () => (
    <div className="p-6 sm:p-8">
      {/* Status header */}
      <div className="mb-5 flex items-center justify-between gap-3">
        <div className="flex min-w-0 items-center gap-3">
          {providerMeta && detectedProvider && (
            <ProviderMark providerId={detectedProvider.id} size="lg" />
          )}
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm font-semibold text-ink">{providerMeta?.label || "Provider"}</span>
              <span className="rounded-[4px] border border-good/40 px-1.5 py-0.5 font-mono text-[10px] text-good">
                Connected
              </span>
            </div>
            <p className="mt-0.5 text-xs text-sub">{providerMeta?.description}</p>
          </div>
        </div>

        <button
          type="button"
          onClick={() => { onApiKeyChange(""); setShowKeyInput(false); }}
          className="grid h-11 w-11 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-raised text-sub transition-colors hover:bg-card hover:text-ink"
          title="Change key"
          aria-label="Change API key"
        >
          <RefreshCw className="h-4 w-4" aria-hidden="true" />
        </button>
      </div>

      {/* Model selector */}
      <div className="space-y-3">
        <div className="relative" ref={modelDropdownRef}>
          <span id="active-model-label" className="mb-1.5 block text-xs font-medium text-sub">
            Active model
          </span>
          <button
            type="button"
            onClick={() => setShowModelDropdown(!showModelDropdown)}
            aria-haspopup="listbox"
            aria-expanded={showModelDropdown}
            aria-labelledby="active-model-label"
            className="flex min-h-12 w-full items-center justify-between gap-3 rounded-[7px] border border-line bg-paper px-3 text-left text-sm transition-colors hover:bg-card"
          >
            <div className="flex min-w-0 flex-1 items-center gap-3">
              <span className="grid h-8 w-8 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-raised">
                <Bot className="h-4 w-4 text-sub" aria-hidden="true" />
              </span>
              <div className="min-w-0">
                <div className="truncate text-sm font-medium text-ink">
                  {effectiveModels.find(m => m.id === selectedModel)?.name || selectedModel || "Select a model"}
                </div>
                {selectedModel && (
                  <div className="truncate font-mono text-[10px] text-hint">{selectedModel}</div>
                )}
              </div>
            </div>
            <ChevronDown
              className={cn(
                "ml-2 h-4 w-4 flex-shrink-0 text-sub transition-transform",
                showModelDropdown && "rotate-180"
              )}
              aria-hidden="true"
            />
          </button>

          {showModelDropdown && (
            <div
              className="absolute z-50 mt-1 w-full overflow-hidden rounded-[10px] border border-line bg-raised shadow-[0_4px_18px_rgba(32,29,24,0.12)]"
              style={{ maxHeight: "min(24rem, calc(100vh - 300px))" }}
            >
              <div className="border-b border-line p-2">
                <div className="relative">
                  <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-hint" aria-hidden="true" />
                  <input
                    type="text"
                    value={modelSearch}
                    onChange={(e) => setModelSearch(e.target.value)}
                    placeholder="Search models…"
                    aria-label="Search models"
                    className="min-h-10 w-full rounded-[7px] border border-line bg-paper pl-9 pr-3 text-sm text-ink placeholder:text-hint"
                    autoFocus
                  />
                </div>
              </div>

              <div className="custom-scrollbar overflow-y-auto" style={{ maxHeight: "16rem" }} role="listbox" aria-label="Models">
                {loadingModels ? (
                  <div className="flex items-center justify-center p-8">
                    <Loader className="h-5 w-5 text-hint" aria-hidden="true" />
                  </div>
                ) : filteredModels.length === 0 ? (
                  <div className="p-6 text-center">
                    <p className="text-xs text-sub">
                      {modelSearch ? `No models match "${modelSearch}"` : "No models loaded"}
                    </p>
                  </div>
                ) : (
                  filteredModels.map((model) => (
                    <button
                      key={model.id}
                      type="button"
                      role="option"
                      aria-selected={selectedModel === model.id}
                      onClick={() => { onModelChange(model.id); setShowModelDropdown(false); setModelSearch(""); }}
                      className={cn(
                        "flex min-h-12 w-full items-center gap-3 border-b border-line px-3 py-2.5 text-left text-sm last:border-0",
                        selectedModel === model.id ? "bg-card" : "hover:bg-paper"
                      )}
                    >
                      <Bot className="h-4 w-4 flex-shrink-0 text-sub" aria-hidden="true" />
                      <div className="min-w-0 flex-1">
                        <div className="truncate font-medium text-ink">{model.name}</div>
                        <div className="truncate font-mono text-[10px] text-hint">{model.id}</div>
                      </div>
                      {selectedModel === model.id && (
                        <CheckCircle className="h-4 w-4 flex-shrink-0 text-good" aria-hidden="true" />
                      )}
                    </button>
                  ))
                )}
              </div>

              <div className="flex items-center justify-between border-t border-line px-3 py-2 font-mono text-[10px] text-hint">
                <span>{effectiveModels.length} models available</span>
                <button
                  type="button"
                  onClick={() => { if (detectedProvider) fetchModels(apiKey, detectedProvider.id); }}
                  className="inline-flex min-h-8 items-center gap-1 text-sub transition-colors hover:text-ink"
                >
                  <RefreshCw className="h-3 w-3" aria-hidden="true" /> Refresh
                </button>
              </div>
            </div>
          )}
        </div>

        {/* Test connection */}
        <div>
          <button
            type="button"
            onClick={testConnection}
            disabled={testStatus === "testing"}
            className={cn(
              "flex min-h-12 w-full items-center justify-between gap-3 rounded-[7px] border p-3.5 text-sm transition-colors",
              testStatus === "success"
                ? "border-good/40 bg-paper"
                : testStatus === "error"
                ? "border-bad/40 bg-paper"
                : "border-line bg-paper hover:bg-card"
            )}
          >
            <div className="flex items-center gap-3">
              <span className="grid h-8 w-8 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-raised">
                {testStatus === "testing" ? (
                  <Loader className="h-4 w-4 text-hint" aria-hidden="true" />
                ) : testStatus === "success" ? (
                  <CheckCircle className="h-4 w-4 text-good" aria-hidden="true" />
                ) : testStatus === "error" ? (
                  <XCircle className="h-4 w-4 text-bad" aria-hidden="true" />
                ) : (
                  <Zap className="h-4 w-4 text-sub" aria-hidden="true" />
                )}
              </span>
              <span className="text-left">
                <span
                  className={cn(
                    "block text-xs font-medium",
                    testStatus === "success" ? "text-good" :
                    testStatus === "error" ? "text-bad" :
                    testStatus === "testing" ? "text-sub" : "text-ink"
                  )}
                >
                  {testStatus === "testing" ? "Testing connection…" :
                   testStatus === "success" ? "Connected" :
                   testStatus === "error" ? "Failed" :
                   "Test connection"}
                </span>
                {testStatus === "idle" && (
                  <span className="block text-[10px] text-sub">Verify API key and provider</span>
                )}
                {testStatus === "testing" && (
                  <span className="block font-mono text-[10px] text-hint">{testElapsed}s</span>
                )}
              </span>
            </div>
            {testStatus === "idle" && (
              <span className="flex flex-shrink-0 items-center gap-1 font-mono text-[10px] text-hint">
                <span>{selectedModel || "auto"}</span>
                <ArrowRight className="h-3 w-3" aria-hidden="true" />
              </span>
            )}
          </button>

          {testMessage && testStatus !== "idle" && (
            <div
              role="status"
              className={cn(
                "mt-2 max-h-32 overflow-y-auto rounded-[7px] border p-3 text-xs leading-relaxed",
                testStatus === "success"
                  ? "border-good/40 bg-paper text-sub"
                  : "border-bad/40 bg-paper text-bad"
              )}
            >
              <div className="mb-1.5 flex items-center gap-2">
                <span
                  className={cn(
                    "h-1.5 w-1.5 rounded-full",
                    testStatus === "success" ? "bg-good" : "bg-bad"
                  )}
                  aria-hidden="true"
                />
                <span
                  className={cn(
                    "font-mono text-[10px] font-medium",
                    testStatus === "success" ? "text-good" : "text-bad"
                  )}
                >
                  {testStatus === "success" ? "Response" : "Error"}
                </span>
              </div>
              {testMessage}
            </div>
          )}
        </div>
      </div>
    </div>
  );

  // ══════════════════════════════════════════════════════════
  // RENDER
  // ══════════════════════════════════════════════════════════
  return (
    <div className="space-y-5">
      {/* Stepper indicator */}
      <div className="flex items-center gap-0 rounded-[10px] border border-line bg-raised p-1">
        {STEP_META.map((step, idx) => {
          const isActive = currentStep === step.id;
          const isPast = STEP_META.findIndex(s => s.id === currentStep) > idx;
          const Icon = step.icon;
          return (
            <div key={step.id} className="flex flex-1 items-center justify-center">
              <div
                className={cn(
                  "flex min-h-10 items-center gap-2 rounded-[7px] px-2 sm:px-3",
                  isActive ? "bg-card text-ink" : isPast ? "text-good" : "text-hint"
                )}
                aria-current={isActive ? "step" : undefined}
              >
                <span
                  className={cn(
                    "grid h-7 w-7 flex-shrink-0 place-items-center rounded-[7px] border",
                    isActive
                      ? "border-line bg-raised text-ink"
                      : isPast
                      ? "border-good/40 bg-paper text-good"
                      : "border-line bg-paper text-hint"
                  )}
                >
                  {isPast ? (
                    <CheckCircle className="h-3.5 w-3.5" aria-hidden="true" />
                  ) : (
                    <Icon className="h-3.5 w-3.5" aria-hidden="true" />
                  )}
                </span>
                <span className="hidden text-[11px] font-medium sm:block">{step.label}</span>
              </div>
              {idx < STEP_META.length - 1 && (
                <div className={cn("mx-1 h-px flex-1", isPast ? "bg-good/40" : "bg-line")} />
              )}
            </div>
          );
        })}
      </div>

      {/* Main card */}
      <div
        className={cn(
          "overflow-hidden rounded-[10px] border bg-raised",
          connectionStatus === "error" ? "border-bad/40" : "border-line"
        )}
      >
        {currentStep === "connect" && renderConnectionStep()}
        {currentStep === "key" && renderKeyStep()}
        {currentStep === "ready" && renderReadyStep()}
      </div>

      {/* Quick status summary when configured */}
      {currentStep === "ready" && providerMeta && detectedProvider && (
        <div className="flex items-center justify-between gap-3 rounded-[10px] border border-line bg-raised px-4 py-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <ProviderMark providerId={detectedProvider.id} size="sm" />
            <div className="min-w-0">
              <span className="text-xs font-medium text-ink">{providerMeta.label}</span>
              <span className="ml-2 font-mono text-[10px] text-hint">{selectedModel}</span>
            </div>
          </div>
          <div className="flex flex-shrink-0 items-center gap-1.5">
            <Wifi className="h-3.5 w-3.5 text-good" aria-hidden="true" />
            <span className="font-mono text-[10px] font-medium text-good">Active</span>
          </div>
        </div>
      )}

      {/* Help text */}
      {currentStep === "key" && !apiKey && (
        <p className="px-4 text-center text-[11px] leading-relaxed text-sub">
          Your API key is stored in your browser for this session only.
          <br />It is never saved to our servers.
        </p>
      )}
    </div>
  );
}

// ══════════════════════════════════════════════════════════════
// PROVIDER BADGE (standalone export)
// ══════════════════════════════════════════════════════════════
export function ProviderBadge({ providerId, size = "sm" }: { providerId: string; size?: "sm" | "md" | "lg" }) {
  const meta = PROVIDER_BRANDING[providerId];
  if (!meta) return null;
  const sizeClass = size === "lg" ? "px-3 py-1.5 text-sm" : size === "md" ? "px-2.5 py-1 text-xs" : "px-2 py-0.5 text-[10px]";
  return (
    <span className={cn("inline-flex items-center gap-1.5 rounded-[7px] border border-line bg-card font-medium text-ink", sizeClass)}>
      <span className="font-mono" aria-hidden="true">{meta.mark}</span>
      {meta.label}
    </span>
  );
}
