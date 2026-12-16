"use client";

import { useState, useEffect, useRef, useCallback, startTransition } from "react";
import { Brain, Search, Clock, Star, Database, Loader, AlertCircle, X } from "lucide-react";

interface Memory {
  id: string;
  text: string;
  timestamp: string;
  category: string;
  importance: number;
}

export function MemoryExplorer() {
  const [isOpen, setIsOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");
  const [memories, setMemories] = useState<Memory[]>([]);
  const [loadingMemories, setLoadingMemories] = useState(false);
  const [loadError, setLoadError] = useState(false);
  const searchInputRef = useRef<HTMLInputElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);

  const filtered = memories.filter(m =>
    m.text.toLowerCase().includes(searchQuery.toLowerCase())
  );

  const loadMemories = useCallback(() => {
    setLoadingMemories(true);
    setLoadError(false);
    fetch(`/api/memories?limit=10`)
      .then((r) => r.json())
      .then((data) => {
        setMemories((data.memories || []).map((m: { id: string; text: string; timestamp: string; category: string; importance: number }) => ({
          id: m.id,
          text: m.text,
          timestamp: m.timestamp ? new Date(m.timestamp).toLocaleString() : "recent",
          category: m.category || "conversation",
          importance: m.importance ?? 0.5,
        })));
      })
      .catch(() => { setLoadError(true); })
      .finally(() => setLoadingMemories(false));
  }, []);

  useEffect(() => {
    if (!isOpen || memories.length > 0) return;
    startTransition(() => { loadMemories(); });
  }, [isOpen, loadMemories, memories.length]);

  useEffect(() => {
    if (isOpen) {
      const t = setTimeout(() => searchInputRef.current?.focus(), 100);
      return () => clearTimeout(t);
    }
  }, [isOpen]);

  const close = useCallback(() => {
    setIsOpen(false);
    setTimeout(() => triggerRef.current?.focus(), 100);
  }, []);

  const handleKeyDown = useCallback((e: React.KeyboardEvent) => {
    if (e.key === "Escape") close();
  }, [close]);

  return (
    <div className="fixed left-4 top-20 z-50">
      <button
        ref={triggerRef}
        onClick={() => (isOpen ? close() : setIsOpen(true))}
        className="grid h-12 w-12 place-items-center rounded-[10px] border border-line bg-raised text-ink transition-colors hover:bg-card"
        aria-label={isOpen ? "Close memory explorer" : "Open memory explorer"}
        aria-expanded={isOpen}
      >
        <Database className="h-5 w-5 text-sub" aria-hidden="true" />
      </button>

      {isOpen && (
        <div
          onKeyDown={handleKeyDown}
          className="absolute left-14 top-0 w-[min(20rem,calc(100vw-5.5rem))] overflow-hidden rounded-[12px] border border-line bg-raised shadow-[0_4px_18px_rgba(32,29,24,0.12)]"
          role="dialog"
          aria-label="Memory explorer"
        >
          <div className="border-b border-line p-4">
            <div className="mb-3 flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Brain className="h-4 w-4 text-sub" aria-hidden="true" />
                <span className="text-sm font-semibold text-ink">Memory Explorer</span>
              </div>
              <button
                onClick={close}
                aria-label="Close memory explorer"
                className="grid h-9 w-9 place-items-center rounded-[7px] text-sub transition-colors hover:bg-card hover:text-ink"
              >
                <X className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
            <div className="relative">
              <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-hint" aria-hidden="true" />
              <input
                ref={searchInputRef}
                type="text"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Search memories…"
                aria-label="Search memories"
                className="min-h-11 w-full rounded-[7px] border border-line bg-surface pl-9 pr-3 text-sm text-ink placeholder:text-hint"
              />
            </div>
          </div>

          <div className="custom-scrollbar max-h-80 overflow-y-auto p-2">
            {loadingMemories && (
              <div className="flex items-center justify-center py-6">
                <Loader className="h-5 w-5 text-hint" aria-hidden="true" />
              </div>
            )}
            {!loadingMemories && loadError && (
              <div className="py-6 text-center">
                <AlertCircle className="mx-auto mb-2 h-6 w-6 text-bad" aria-hidden="true" />
                <p className="mb-2 text-xs text-sub">Failed to load memories</p>
                <button
                  onClick={loadMemories}
                  className="min-h-10 rounded-[7px] border border-line bg-surface px-3 text-xs font-medium text-ink hover:bg-card"
                >
                  Retry
                </button>
              </div>
            )}
            {!loadingMemories && !loadError && filtered.length === 0 && (
              <div className="py-6 text-center">
                <p className="text-xs text-sub">{searchQuery ? "No matching memories" : "No memories yet"}</p>
              </div>
            )}
            {filtered.map((memory) => (
              <div
                key={memory.id}
                className="cursor-pointer rounded-[7px] p-3 transition-colors hover:bg-card"
              >
                <div className="flex items-start gap-3">
                  <div className="grid h-8 w-8 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-surface">
                    <Clock className="h-4 w-4 text-sub" aria-hidden="true" />
                  </div>
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm text-ink">{memory.text}</p>
                    <div className="mt-1 flex items-center gap-2">
                      <span className="font-mono text-[10px] text-hint">{memory.timestamp}</span>
                      <div className="flex items-center gap-0.5" aria-hidden="true">
                        {Array.from({ length: Math.round(memory.importance * 5) }).map((_, i) => (
                          <Star key={i} className="h-2.5 w-2.5 fill-ink text-ink" />
                        ))}
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            ))}
          </div>

          <div className="flex items-center justify-between border-t border-line px-4 py-2.5 font-mono text-[10px] text-hint">
            <span>{filtered.length} memories</span>
            <span>api: backend</span>
          </div>
        </div>
      )}
    </div>
  );
}
