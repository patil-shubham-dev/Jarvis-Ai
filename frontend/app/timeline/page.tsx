"use client";

import { useState, useMemo } from "react";
import {
  ListChecks, CheckCircle, Circle, Loader, XCircle, ArrowRight,
  Wrench, Brain, MessageSquare, type LucideIcon,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { useWS } from "@/hooks/WebSocketContext";
import type { WSMessage } from "@/hooks/useWebSocket";

interface TimelineEntry {
  id: string;
  type: "plan" | "step" | "tool" | "thought" | "message";
  description: string;
  status: "pending" | "running" | "success" | "failed";
  timestamp: string;
  agent?: string;
  duration_ms?: number;
}

interface RawTimelineItem {
  id?: string;
  type?: TimelineEntry["type"];
  description?: string;
  status?: string;
  timestamp?: string;
  agent?: string;
  duration_ms?: number;
}

function normalizeStatus(status: unknown, fallback: TimelineEntry["status"] = "pending"): TimelineEntry["status"] {
  return status === "pending" || status === "running" || status === "success" || status === "failed"
    ? status
    : fallback;
}

function toEntry(s: RawTimelineItem): TimelineEntry {
  return {
    id: s.id || "",
    type: s.type || "step",
    description: s.description || "",
    status: normalizeStatus(s.status),
    timestamp: s.timestamp || "",
    agent: s.agent,
    duration_ms: s.duration_ms,
  };
}

function wsToTimeline(messages: WSMessage[]): TimelineEntry[] {
  const result: TimelineEntry[] = [];
  for (const m of messages) {
    if (m.type === "plan" && Array.isArray(m.steps)) {
      m.steps.forEach((s, i: number) => {
        result.push(toEntry({
          id: s.id || `step_${i}`,
          description: s.description || s.step || "",
          timestamp: m.timestamp,
          type: "step",
        }));
      });
    } else if (m.type === "thought") {
      result.push(toEntry({ id: `thought_${result.length}`, description: m.content, agent: m.agent || "orchestrator", status: "success", timestamp: m.timestamp, type: "thought" }));
    } else if (m.type === "tool") {
      result.push(toEntry({ id: `tool_${result.length}`, description: `${m.tool}${m.args ? `(${String(m.args).slice(0, 60)})` : ""}`, agent: "executor", status: normalizeStatus(m.status, "success"), timestamp: m.timestamp, duration_ms: m.duration_ms, type: "tool" }));
    } else if (m.type === "step_started") {
      result.push(toEntry({ id: m.step_id, description: m.content || "Step started", status: "running", timestamp: m.timestamp, type: "step" }));
    } else if (m.type === "step_completed") {
      result.push(toEntry({ id: m.step_id, description: m.content || "Step completed", status: m.status === "completed" ? "success" : "failed", timestamp: m.timestamp, type: "step" }));
    } else if (m.type === "stream_start") {
      result.push(toEntry({ id: `msg_${result.length}`, description: "Assistant response started", status: "running", timestamp: m.timestamp, type: "message" }));
    } else if (m.type === "stream_end") {
      result.push(toEntry({ id: `msg_${result.length}`, description: "Response complete", status: "success", timestamp: m.timestamp, type: "message" }));
    }
  }
  return result;
}

const typeIcons: Record<TimelineEntry["type"], LucideIcon> = {
  plan: ListChecks,
  step: ArrowRight,
  tool: Wrench,
  thought: Brain,
  message: MessageSquare,
};

const statusIcons: Record<TimelineEntry["status"], LucideIcon> = {
  pending: Circle,
  running: Loader,
  success: CheckCircle,
  failed: XCircle,
};

const statusLabels: Record<TimelineEntry["status"], string> = {
  pending: "Pending",
  running: "Running",
  success: "Done",
  failed: "Failed",
};

const statusColors: Record<TimelineEntry["status"], string> = {
  pending: "text-hint",
  running: "text-accent",
  success: "text-good",
  failed: "text-bad",
};

export default function TimelinePage() {
  const { messages } = useWS();
  const [filterType, setFilterType] = useState<string>("all");

  const allEntries = useMemo(() => wsToTimeline(messages), [messages]);

  const filtered = filterType === "all"
    ? allEntries
    : allEntries.filter((e) => e.type === filterType);

  return (
    <div className="min-h-screen bg-paper p-4 pb-28 sm:p-6">
      <div className="mx-auto max-w-3xl">
        <div className="mb-8 flex items-center gap-3">
          <div className="grid h-10 w-10 place-items-center rounded-[7px] border border-line bg-raised">
            <ListChecks className="h-5 w-5 text-ink" aria-hidden="true" />
          </div>
          <div>
            <h1 className="text-xl font-semibold text-ink">Action Timeline</h1>
            <p className="text-sm text-sub">Real-time agent execution trace</p>
          </div>
        </div>

        <div className="no-scrollbar mb-6 flex items-center gap-2 overflow-x-auto pb-1">
          {["all", "plan", "step", "tool", "thought"].map((type) => (
            <button
              key={type}
              onClick={() => setFilterType(type)}
              aria-pressed={filterType === type}
              className={cn(
                "min-h-10 whitespace-nowrap rounded-[7px] border px-3 text-xs font-medium transition-colors",
                filterType === type
                  ? "border-ink bg-ink text-paper"
                  : "border-line bg-raised text-sub hover:bg-card hover:text-ink"
              )}
            >
              {type.charAt(0).toUpperCase() + type.slice(1)}
            </button>
          ))}
        </div>

        {filtered.length === 0 ? (
          <div className="rounded-[10px] border border-line bg-raised px-4 py-10 text-center">
            <ListChecks className="mx-auto mb-3 h-7 w-7 text-hint" aria-hidden="true" />
            <h2 className="font-serif text-lg text-ink">No timeline entries yet</h2>
            <p className="mt-1 text-sm text-sub">Steps appear here while Jarvis works on a task.</p>
          </div>
        ) : (
          <div className="relative">
            <div className="absolute bottom-0 left-5 top-0 w-px -translate-x-1/2 bg-line" aria-hidden="true" />

            {filtered.map((entry) => {
              const StatusIcon = statusIcons[entry.status];
              const TypeIcon = typeIcons[entry.type];

              return (
                <div key={entry.id} className="relative flex items-start gap-4 pb-6">
                  <div className="relative z-10 grid h-10 w-10 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-raised">
                    <TypeIcon className="h-4 w-4 text-sub" aria-hidden="true" />
                  </div>

                  <div className="min-w-0 flex-1 rounded-[10px] border border-line bg-raised px-4 py-3">
                    <div className="flex flex-wrap items-start justify-between gap-2">
                      <p className="text-sm leading-relaxed text-ink">{entry.description}</p>
                      <span className="inline-flex flex-shrink-0 items-center gap-1.5 font-mono text-[10px] text-sub">
                        <StatusIcon
                          className={cn("h-3.5 w-3.5", statusColors[entry.status], entry.status === "running" && "animate-spin")}
                          aria-hidden="true"
                        />
                        {statusLabels[entry.status]}
                      </span>
                    </div>
                    <div className="mt-1.5 flex flex-wrap items-center gap-3 font-mono text-[10px] text-hint">
                      {entry.timestamp && <span>{entry.timestamp}</span>}
                      {entry.agent && (
                        <span className="rounded-[4px] border border-line bg-card px-1.5 py-0.5">{entry.agent}</span>
                      )}
                      {entry.duration_ms !== undefined && (
                        <span>{(entry.duration_ms / 1000).toFixed(1)}s</span>
                      )}
                      <span>{entry.type}</span>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
