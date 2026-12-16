"use client";

import { Wrench, ArrowRight, CheckCircle, XCircle, Loader } from "lucide-react";
import { cn } from "@/lib/utils";

interface ToolCall {
  id: string;
  tool: string;
  status: "pending" | "running" | "success" | "failed";
  args?: string;
  result?: string;
  duration_ms?: number;
}

interface ToolCallViewProps {
  calls: ToolCall[];
  visible: boolean;
}

const statusMeta: Record<ToolCall["status"], { icon: React.ComponentType<{ className?: string }>; color: string; word: string }> = {
  pending: { icon: Wrench, color: "text-hint", word: "Pending" },
  running: { icon: Loader, color: "text-accent", word: "Running" },
  success: { icon: CheckCircle, color: "text-good", word: "Done" },
  failed: { icon: XCircle, color: "text-bad", word: "Failed" },
};

export function ToolCallView({ calls, visible }: ToolCallViewProps) {
  if (!visible || calls.length === 0) return null;

  return (
    <div
      className="fixed bottom-24 right-4 z-50 w-72 max-w-[calc(100vw-2rem)] max-sm:hidden"
      aria-live="polite"
    >
      {calls.map((call) => {
        const meta = statusMeta[call.status] || statusMeta.pending;
        const Icon = meta.icon;

        return (
          <div
            key={call.id}
            className="mb-2 rounded-[10px] border border-line bg-raised p-3 shadow-[0_4px_18px_rgba(32,29,24,0.08)]"
          >
            <div className="flex items-start gap-3">
              <div className="grid h-8 w-8 flex-shrink-0 place-items-center rounded-[7px] border border-line bg-surface">
                <Icon
                  className={cn("h-4 w-4", meta.color, call.status === "running" && "animate-spin")}
                  aria-hidden="true"
                />
              </div>
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
                  <span className="font-mono text-[11px] font-medium text-ink">{call.tool}</span>
                  <span className="font-mono text-[10px] text-hint">{meta.word}</span>
                  {call.duration_ms !== undefined && (
                    <span className="font-mono text-[10px] text-hint">
                      {(call.duration_ms / 1000).toFixed(1)}s
                    </span>
                  )}
                </div>
                {call.args && (
                  <p className="mt-1 truncate font-mono text-[10px] text-sub">{call.args}</p>
                )}
                {call.result && (
                  <p className="mt-1 flex items-start gap-1 text-[11px] text-sub">
                    <ArrowRight className="mt-0.5 h-3 w-3 flex-shrink-0 text-hint" aria-hidden="true" />
                    <span className="truncate">{call.result}</span>
                  </p>
                )}
              </div>
            </div>
          </div>
        );
      })}
    </div>
  );
}
