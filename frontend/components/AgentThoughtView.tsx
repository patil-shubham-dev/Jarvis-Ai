"use client";

import { Brain } from "lucide-react";

interface AgentThought {
  agent: string;
  content: string;
  type?: string;
}

interface AgentThoughtViewProps {
  thoughts: AgentThought[];
  visible: boolean;
}

export function AgentThoughtView({ thoughts, visible }: AgentThoughtViewProps) {
  if (!visible || thoughts.length === 0) return null;

  const latest = thoughts.slice(-3);

  return (
    <div
      className="fixed bottom-24 left-4 z-50 w-[min(20rem,calc(100vw-2rem))] max-sm:hidden"
      aria-live="polite"
    >
      {latest.map((thought, idx) => (
        <div
          key={`${thought.agent}-${idx}-${thought.content.slice(0, 20)}`}
          className="mb-2 rounded-[10px] border border-line bg-raised p-3 shadow-[0_4px_18px_rgba(32,29,24,0.08)]"
        >
          <div className="flex items-start gap-2">
            <Brain className="mt-0.5 h-4 w-4 flex-shrink-0 text-sub" aria-hidden="true" />
            <div className="min-w-0">
              <div className="mb-1 flex items-center gap-2">
                <span className="font-mono text-[10px] text-sub">{thought.agent}</span>
                <span className="font-mono text-[10px] text-hint">thought</span>
              </div>
              <p className="text-xs leading-relaxed text-ink">{thought.content}</p>
            </div>
          </div>
        </div>
      ))}
    </div>
  );
}
