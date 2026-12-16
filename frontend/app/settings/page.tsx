"use client";

import { useState, useId } from "react";
import {
  Settings, Key, Globe, Smartphone, Save,
  CheckCircle, Bell, Brain,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { AIProviderCard } from "@/components/AIProviderCard";

const API_BASE = process.env.NEXT_PUBLIC_API_URL || "http://localhost:8000";

interface ProviderInfo { id: string; name: string; }
interface ModelInfo { id: string; name: string; provider: string; }

function applyTheme(theme: string) {
  if (typeof document === "undefined") return;
  const prefersDark =
    typeof window !== "undefined" &&
    window.matchMedia("(prefers-color-scheme: dark)").matches;
  const isDark = theme === "dark" || (theme === "system" && prefersDark);
  document.documentElement.classList.toggle("dark", isDark);
}

export default function SettingsPage() {
  const [activeSection, setActiveSection] = useState("api");
  const [saved, setSaved] = useState(false);
  const [apiKey, setApiKey] = useState(() => {
    if (typeof window === "undefined") return "";
    try { return sessionStorage.getItem("jarvis_api_key") || ""; } catch { return ""; }
  });
  const [detectedProvider] = useState<ProviderInfo | null>(() => {
    if (typeof window === "undefined") return null;
    try {
      const p = sessionStorage.getItem("jarvis_provider");
      if (p && p !== "null") return { id: p, name: p.charAt(0).toUpperCase() + p.slice(1) };
    } catch {}
    return null;
  });
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [selectedModel, setSelectedModel] = useState(() => {
    if (typeof window === "undefined") return "";
    try { return sessionStorage.getItem("jarvis_model") || ""; } catch { return ""; }
  });

  const defaultSettings = {
    theme: "light", auto_connect: true, voice_wake: false,
    screen_capture: false, memory_enabled: true, analytics: false, notifications: true,
  };
  const [settings, setSettings] = useState<typeof defaultSettings>(() => {
    if (typeof window === "undefined") return defaultSettings;
    try {
      const stored = localStorage.getItem("jarvis_settings");
      if (stored) {
        const parsed = JSON.parse(stored);
        applyTheme(parsed.theme || "light");
        return { ...defaultSettings, ...parsed };
      }
    } catch (e) { console.warn("Failed to parse stored settings", e); }
    return defaultSettings;
  });
  const [showSaveIndicator, setShowSaveIndicator] = useState(false);

  const handleSave = () => {
    const safe = { ...settings };
    localStorage.setItem("jarvis_settings", JSON.stringify(safe));
    sessionStorage.setItem("jarvis_api_key", apiKey);
    sessionStorage.setItem("jarvis_model", selectedModel);
    sessionStorage.setItem("jarvis_provider", detectedProvider?.id || "");
    applyTheme(settings.theme);
    setSaved(true);
    setShowSaveIndicator(true);
    setTimeout(() => { setSaved(false); setShowSaveIndicator(false); }, 2500);
  };

  const apiSection = (
    <AIProviderCard
      apiKey={apiKey}
      detectedProvider={detectedProvider}
      selectedModel={selectedModel}
      models={models}
      onApiKeyChange={(key) => setApiKey(key)}
      onModelChange={(model) => setSelectedModel(model)}
      onModelsFetched={(fetched) => setModels(fetched)}
    />
  );

  const sections = [
    { id: "api", title: "API Key", icon: Key, desc: "Bring Your Own Key — auto-detects provider", content: apiSection },
    {
      id: "model", title: "Preferences", icon: Globe, desc: "Theme and behavior settings",
      content: (
        <div className="space-y-3">
          <SettingCard label="Theme" desc="Color scheme" htmlFor="theme-select" control={
            <select
              id="theme-select"
              value={settings.theme}
              onChange={(e) => setSettings((s) => ({ ...s, theme: e.target.value }))}
              className="min-h-11 rounded-[7px] border border-line bg-surface px-3 text-sm text-ink"
            >
              <option value="light">Light</option>
              <option value="dark">Dark</option>
              <option value="system">System</option>
            </select>
          } />
        </div>
      ),
    },
    {
      id: "android", title: "Android", icon: Smartphone, desc: "Device integration",
      content: (
        <div className="space-y-3">
          <ToggleCard label="Auto-connect to device" desc="Pair with Android device" checked={settings.auto_connect} onChange={(v) => setSettings((s) => ({ ...s, auto_connect: v }))} />
          <ToggleCard label="Wake word detection" desc="'Hey Jarvis' wake word" checked={settings.voice_wake} onChange={(v) => setSettings((s) => ({ ...s, voice_wake: v }))} />
          <ToggleCard label="Screen capture" desc="Allow vision tasks" checked={settings.screen_capture} onChange={(v) => setSettings((s) => ({ ...s, screen_capture: v }))} />
        </div>
      ),
    },
    {
      id: "notifications", title: "Notifications", icon: Bell, desc: "Alert and reminder preferences",
      content: (
        <div className="space-y-3">
          <ToggleCard label="Notifications" desc="Receive alerts from Jarvis" checked={settings.notifications} onChange={(v) => setSettings((s) => ({ ...s, notifications: v }))} />
          <div className="rounded-[10px] border border-line bg-raised p-4">
            <p className="text-sm leading-relaxed text-sub">Notifications are managed by the backend service. Enable this to receive proactive alerts, reminders, and memory summaries.</p>
          </div>
        </div>
      ),
    },
    {
      id: "memory", title: "Memory", icon: Brain, desc: "Persistent storage",
      content: (
        <div className="space-y-3">
          <ToggleCard label="Memory enabled" desc="Allow Jarvis to remember conversations" checked={settings.memory_enabled} onChange={(v) => setSettings((s) => ({ ...s, memory_enabled: v }))} />
          <ToggleCard label="Usage analytics" desc="Help improve Jarvis" checked={settings.analytics} onChange={(v) => setSettings((s) => ({ ...s, analytics: v }))} />
          <button
            onClick={async () => { try { await fetch(`${API_BASE}/api/memories`, { method: "DELETE" }); } catch {} }}
            className="w-full rounded-[10px] border border-bad/30 bg-raised p-4 text-left transition-colors hover:bg-card"
          >
            <div className="flex items-center justify-between gap-4">
              <div>
                <span className="block text-sm font-medium text-bad">Clear all memory</span>
                <p className="mt-0.5 text-xs leading-relaxed text-sub">Delete all stored memories</p>
              </div>
              <span className="flex-shrink-0 rounded-[7px] border border-bad/40 px-3 py-1.5 text-xs font-medium text-bad">Clear</span>
            </div>
          </button>
        </div>
      ),
    },
  ];

  return (
    <div className="min-h-screen bg-paper p-4 pb-28 sm:p-6">
      <div className="mx-auto max-w-4xl">
        <div className="mb-6 flex items-center justify-between gap-4 sm:mb-8">
          <div className="flex items-center gap-3">
            <div className="grid h-10 w-10 place-items-center rounded-[7px] border border-line bg-raised">
              <Settings className="h-5 w-5 text-ink" aria-hidden="true" />
            </div>
            <div>
              <h1 className="text-xl font-semibold text-ink">Settings</h1>
              <p className="hidden text-sm text-sub sm:block">Configure Jarvis AI OS</p>
            </div>
          </div>
          <button
            onClick={handleSave}
            className={cn(
              "inline-flex min-h-12 items-center gap-2 rounded-[7px] px-4 text-sm font-medium transition-colors",
              saved
                ? "border border-good/40 bg-raised text-good"
                : "bg-ink text-paper hover:opacity-90"
            )}
          >
            {saved ? <><CheckCircle className="h-4 w-4" aria-hidden="true" /> Saved</> : <><Save className="h-4 w-4" aria-hidden="true" /> Save</>}
          </button>
        </div>

        <div className="flex flex-col gap-4 sm:flex-row sm:gap-6">
          <div className="flex-shrink-0 sm:w-48">
            <div className="no-scrollbar sticky top-6 flex gap-1 overflow-x-auto pb-2 sm:flex-col sm:overflow-visible sm:pb-0">
              {sections.map((s) => {
                const Icon = s.icon;
                const isActive = activeSection === s.id;
                return (
                  <button
                    key={s.id}
                    onClick={() => setActiveSection(s.id)}
                    aria-current={isActive ? "true" : undefined}
                    className={cn(
                      "flex min-h-12 items-center gap-2.5 whitespace-nowrap rounded-[7px] px-3 text-left text-sm transition-colors sm:whitespace-normal",
                      isActive
                        ? "bg-card font-medium text-ink"
                        : "text-sub hover:bg-card/60 hover:text-ink"
                    )}
                  >
                    <Icon className="h-4 w-4 flex-shrink-0" aria-hidden="true" />
                    <span>{s.title}</span>
                  </button>
                );
              })}
            </div>
          </div>

          <div className="min-w-0 flex-1">
            {sections.map((s) => {
              if (s.id !== activeSection) return null;
              const Icon = s.icon;
              return (
                <div key={s.id}>
                  <div className="mb-5 flex items-center gap-3">
                    <div className="grid h-10 w-10 place-items-center rounded-[7px] border border-line bg-raised">
                      <Icon className="h-5 w-5 text-ink" aria-hidden="true" />
                    </div>
                    <div>
                      <h2 className="text-lg font-semibold text-ink">{s.title}</h2>
                      <p className="text-sm text-sub">{s.desc}</p>
                    </div>
                  </div>
                  {s.content}
                </div>
              );
            })}
          </div>
        </div>
      </div>

      {showSaveIndicator && (
        <div
          role="status"
          className="fixed bottom-28 left-1/2 z-50 flex -translate-x-1/2 items-center gap-2 rounded-[10px] border border-line bg-raised px-4 py-3 text-xs font-medium text-ink shadow-[0_4px_18px_rgba(32,29,24,0.12)]"
        >
          <CheckCircle className="h-4 w-4 text-good" aria-hidden="true" />
          Settings saved
        </div>
      )}
    </div>
  );
}

function ToggleCard({ label, desc, checked, onChange }: {
  label: string; desc: string; checked: boolean; onChange: (v: boolean) => void;
}) {
  const labelId = useId();
  const descId = useId();
  return (
    <div className="rounded-[10px] border border-line bg-raised p-4">
      <div className="flex items-center justify-between gap-4">
        <div>
          <span id={labelId} className="block text-sm font-medium text-ink">{label}</span>
          <p id={descId} className="mt-0.5 text-xs text-sub">{desc}</p>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={checked}
          aria-labelledby={labelId}
          aria-describedby={descId}
          onClick={() => onChange(!checked)}
          className="inline-flex min-h-12 min-w-12 flex-shrink-0 items-center justify-center rounded-[7px]"
        >
          <span
            aria-hidden="true"
            className={cn(
              "relative inline-flex h-6 w-10 items-center rounded-full border transition-colors",
              checked ? "border-accent bg-accent" : "border-hint bg-card"
            )}
          >
            <span
              className={cn(
                "absolute h-[18px] w-[18px] rounded-full border border-line bg-raised transition-transform",
                checked ? "translate-x-[19px]" : "translate-x-[2px]"
              )}
            />
          </span>
        </button>
      </div>
    </div>
  );
}

function SettingCard({ label, desc, control, htmlFor }: {
  label: string; desc: string; control: React.ReactNode; htmlFor?: string;
}) {
  return (
    <div className="rounded-[10px] border border-line bg-raised p-4">
      <div className="flex items-center justify-between gap-4">
        <div>
          <label htmlFor={htmlFor} className="block text-sm font-medium text-ink">{label}</label>
          <p className="mt-0.5 text-xs text-sub">{desc}</p>
        </div>
        {control}
      </div>
    </div>
  );
}
