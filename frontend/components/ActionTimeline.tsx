"use client";

import { CheckCircle, Circle, Loader, XCircle, ListChecks, Clock } from "lucide-react";
import { cn } from "@/lib/utils";

interface TimelineStep {
  id: string;
  description: string;
  status: "pending" | "running" | "success" | "failed";
  timestamp?: string;
}

interface ActionTimelineProps {
  steps: TimelineStep[];
  visible: boolean;
}

const statusMeta: Record<string, { icon: React.ComponentType<{ className?: string }>; color: string; word: string }> = {
  pending: { icon: Circle, color: "text-hint", word: "Pending" },
  running: { icon: Loader, color: "text-accent", word: "Running" },
  success: { icon: CheckCircle, color: "text-good", word: "Done" },
  failed: { icon: XCircle, color: "text-bad", word: "Failed" },
};

export function ActionTimeline({ steps, visible }: ActionTimelineProps) {
  if (!visible || steps.length === 0) return null;

  return (
    <div className="fixed right-4 top-20 z-50 w-72 max-sm:hidden">
      <div
        className="overflow-hidden rounded-[12px] border border-line bg-raised shadow-[0_4px_18px_rgba(32,29,24,0.10)]"
        aria-live="polite"
      >
        <div className="flex items-center justify-between border-b border-line px-4 py-3">
          <div className="flex items-center gap-2">
            <ListChecks className="h-4 w-4 text-sub" aria-hidden="true" />
            <span className="text-sm font-semibold text-ink">Action Timeline</span>
          </div>
          <span className="font-mono text-[10px] text-hint">{steps.length} steps</span>
        </div>

        <div className="custom-scrollbar max-h-96 space-y-0.5 overflow-y-auto p-2">
          {steps.map((step, idx) => {
            const meta = statusMeta[step.status] || statusMeta.pending;
            const Icon = meta.icon;
            const isLast = idx === steps.length - 1;

            return (
              <div key={step.id} className="relative flex items-start gap-3 rounded-[7px] p-2">
                {!isLast && (
                  <div className="absolute left-[22px] top-9 bottom-0 w-px bg-line" aria-hidden="true" />
                )}

                <div className="grid h-7 w-7 flex-shrink-0 place-items-center rounded-full border border-line bg-surface">
                  <Icon
                    className={cn("h-3.5 w-3.5", meta.color, step.status === "running" && "animate-spin")}
                    aria-hidden="true"
                  />
                </div>

                <div className="min-w-0 flex-1 pt-0.5">
                  <p className="truncate text-[13px] leading-snug text-ink" title={step.description}>
                    {step.description}
                  </p>
                  <div className="mt-1 flex items-center gap-2 font-mono text-[10px] text-hint">
                    <span>{meta.word}</span>
                    {step.timestamp && (
                      <span className="inline-flex items-center gap-1">
                        <Clock className="h-3 w-3" aria-hidden="true" />
                        {step.timestamp}
                      </span>
                    )}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
}
