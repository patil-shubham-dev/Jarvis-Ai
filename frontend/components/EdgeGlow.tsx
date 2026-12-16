"use client";

interface EdgeGlowProps {
  active: boolean;
  type?: "thinking" | "executing" | "listening" | "error" | "idle";
}

/**
 * A single hairline trace at the top edge while Jarvis is working.
 * No neon edges, no pulse glow; one amber indicator that stops under
 * prefers-reduced-motion.
 */
export const EdgeGlow = ({ active }: EdgeGlowProps) => {
  if (!active) return null;
  return (
    <div
      className="fixed top-0 left-0 right-0 z-[100] h-0.5 overflow-hidden pointer-events-none"
      aria-hidden="true"
    >
      <div className="trace-run h-full w-1/4 bg-accent" />
    </div>
  );
};
