"use client";

import { useState, useEffect } from "react";
import { Brain, Search, Clock, Star, Database, RefreshCw, Trash2, Loader } from "lucide-react";
import { cn } from "@/lib/utils";

interface MemoryEntry {
  id: string;
  text: string;
  timestamp: string;
  category: string;
  importance: number;
  module: string;
}

interface MemoryApiEntry {
  id?: string;
  text?: string;
  timestamp?: string;
  category?: string;
  importance?: number;
  module?: string;
}

interface MemoryApiResponse {
  memories?: MemoryApiEntry[];
}

const categories = ["all", "conversation", "action", "preference", "task", "meeting"];

export default function MemoryPage() {
  const [searchQuery, setSearchQuery] = useState("");
  const [selectedCategory, setSelectedCategory] = useState("all");
  const [memories, setMemories] = useState<MemoryEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    let cancelled = false;

    fetch(`/api/memories${searchQuery ? `?query=${encodeURIComponent(searchQuery)}` : ""}`, {
      signal: controller.signal,
    })
      .then((r) => r.json() as Promise<MemoryApiResponse>)
      .then((data) => {
        if (cancelled) return;
        setMemories((data.memories || []).map((m, idx): MemoryEntry => ({
          id: m.id ?? `memory_${idx}_${m.timestamp ?? ""}`,
          text: m.text ?? "",
          timestamp: m.timestamp ?? "",
          category: m.category ?? "conversation",
          importance: m.importance ?? 0.5,
          module: m.module || "chat",
        })));
      })
      .catch((err) => {
        if (cancelled) return;
        if (err?.name !== "AbortError") console.error("Failed to fetch memories:", err);
        setMemories([]);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [searchQuery, reloadKey]);

  const filtered = memories.filter((m) => {
    const matchesCategory = selectedCategory === "all" || m.category === selectedCategory;
    return matchesCategory;
  });

  return (
    <div className="min-h-screen bg-paper p-4 pb-28 sm:p-6">
      <div className="mx-auto max-w-4xl">
        <div className="mb-8 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="grid h-10 w-10 place-items-center rounded-[7px] border border-line bg-raised">
              <Brain className="h-5 w-5 text-ink" aria-hidden="true" />
            </div>
            <div>
              <h1 className="text-xl font-semibold text-ink">Memory Explorer</h1>
              <p className="text-sm text-sub">Browse Jarvis&apos;s persistent memory</p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            <button
              onClick={() => { setLoading(true); setReloadKey((n) => n + 1); }}
              aria-label="Refresh memories"
              title="Refresh"
              className="grid h-12 w-12 place-items-center rounded-[7px] border border-line bg-raised text-sub transition-colors hover:bg-card hover:text-ink"
            >
              <RefreshCw className="h-4 w-4" aria-hidden="true" />
            </button>
            <button
              onClick={() => { setLoading(true); setMemories([]); setSearchQuery(""); setReloadKey((n) => n + 1); }}
              aria-label="Clear search and reload memories"
              title="Clear and reload"
              className="grid h-12 w-12 place-items-center rounded-[7px] border border-line bg-raised text-sub transition-colors hover:bg-card hover:text-ink"
            >
              <Trash2 className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        </div>

        <div className="relative mb-6">
          <Search className="absolute left-4 top-1/2 h-4 w-4 -translate-y-1/2 text-hint" aria-hidden="true" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => { setLoading(true); setSearchQuery(e.target.value); }}
            placeholder="Search all memories…"
            aria-label="Search all memories"
            className="min-h-12 w-full rounded-[10px] border border-line bg-raised pl-11 pr-4 text-sm text-ink placeholder:text-hint"
          />
        </div>

        <div className="no-scrollbar mb-6 flex items-center gap-2 overflow-x-auto pb-1">
          {categories.map((cat) => (
            <button
              key={cat}
              onClick={() => setSelectedCategory(cat)}
              aria-pressed={selectedCategory === cat}
              className={cn(
                "min-h-10 whitespace-nowrap rounded-[7px] border px-3 text-xs font-medium transition-colors",
                selectedCategory === cat
                  ? "border-ink bg-ink text-paper"
                  : "border-line bg-raised text-sub hover:bg-card hover:text-ink"
              )}
            >
              {cat === "all" ? "All Categories" : cat.charAt(0).toUpperCase() + cat.slice(1)}
            </button>
          ))}
        </div>

        <div className="space-y-3">
          {filtered.map((memory) => (
            <div
              key={memory.id}
              className="rounded-[10px] border border-line bg-raised p-4"
            >
              <div className="flex items-start gap-4">
                <div className="grid h-10 w-10 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-card text-sub">
                  <Brain className="h-5 w-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <p className="text-sm leading-relaxed text-ink">{memory.text}</p>
                  <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 font-mono text-[10px] text-hint">
                    <span className="inline-flex items-center gap-1">
                      <Clock className="h-3 w-3" aria-hidden="true" />
                      {memory.timestamp}
                    </span>
                    <span className="rounded-[4px] border border-line bg-card px-1.5 py-0.5">
                      {memory.module}
                    </span>
                    <span>{memory.category}</span>
                    <span
                      className="inline-flex items-center gap-0.5"
                      role="img"
                      aria-label={`Importance ${Math.round(memory.importance * 5)} of 5`}
                    >
                      {Array.from({ length: 5 }).map((_, i) => (
                        <Star
                          key={i}
                          className={cn(
                            "h-2.5 w-2.5",
                            i < Math.round(memory.importance * 5)
                              ? "fill-ink text-ink"
                              : "text-line"
                          )}
                          aria-hidden="true"
                        />
                      ))}
                    </span>
                  </div>
                </div>
              </div>
            </div>
          ))}

          {loading && (
            <div className="rounded-[10px] border border-line bg-raised px-4 py-10 text-center">
              <Loader className="mx-auto mb-3 h-5 w-5 text-hint" aria-hidden="true" />
              <p className="text-sm text-sub">Loading memories…</p>
            </div>
          )}
          {!loading && filtered.length === 0 && (
            <div className="rounded-[10px] border border-line bg-raised px-4 py-10 text-center">
              <Database className="mx-auto mb-3 h-7 w-7 text-hint" aria-hidden="true" />
              <h2 className="font-serif text-lg text-ink">No memories found</h2>
              <p className="mt-1 text-sm text-sub">Try a different search or category.</p>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
