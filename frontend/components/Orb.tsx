"use client";

import { cn } from "@/lib/utils";

interface OrbProps {
  state?: "idle" | "thinking" | "listening" | "speaking";
  className?: string;
}

const STATE_LABEL: Record<NonNullable<OrbProps["state"]>, string> = {
  idle: "Jarvis is idle",
  thinking: "Jarvis is working",
  listening: "Jarvis is listening",
  speaking: "Jarvis is responding",
};

/**
 * The quiet instrument: a paper disc with hairline rings. One amber trace
 * marks live work; at rest nothing moves.
 */
export const Orb = ({ state = "idle", className }: OrbProps) => {
  const isActive = state !== "idle";

  return (
    <div
      role="img"
      aria-label={STATE_LABEL[state]}
      className={cn("relative flex items-center justify-center w-52 h-52 sm:w-60 sm:h-60", className)}
    >
      <svg
        viewBox="0 0 240 240"
        className="w-full h-full overflow-visible"
        fill="none"
        aria-hidden="true"
      >
        <circle cx="120" cy="120" r="112" stroke="var(--color-line)" strokeWidth="1" />
        <circle cx="120" cy="120" r="92" fill="var(--color-raised)" stroke="var(--color-line)" strokeWidth="1" />
        <circle cx="120" cy="120" r="64" stroke="var(--color-line)" strokeWidth="1" />
        <circle cx="120" cy="120" r="34" fill="var(--color-surface)" stroke="var(--color-line)" strokeWidth="1" />
        {isActive && (
          <circle
            className="orb-trace"
            cx="120"
            cy="120"
            r="102"
            stroke="var(--color-accent)"
            strokeWidth="2"
            strokeLinecap="round"
            strokeDasharray={state === "thinking" ? "110 530" : "180 460"}
            style={{ transformOrigin: "120px 120px", animation: "orb-spin 5s linear infinite" }}
          />
        )}
        <circle
          cx="120"
          cy="120"
          r="4"
          fill={isActive ? "var(--color-accent)" : "var(--color-ink)"}
          className={isActive ? "orb-dot" : undefined}
        />
      </svg>
      <style>{`
        @keyframes orb-spin {
          to { transform: rotate(360deg); }
        }
        @keyframes orb-pulse {
          0%, 100% { opacity: 1; }
          50% { opacity: 0.35; }
        }
        .orb-dot { animation: orb-pulse 2.4s ease-in-out infinite; }
        @media (prefers-reduced-motion: reduce) {
          .orb-trace, .orb-dot { animation: none !important; }
        }
      `}</style>
    </div>
  );
};
