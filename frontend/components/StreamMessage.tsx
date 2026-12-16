"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import type { Components } from "react-markdown";
import { AlertCircle, RefreshCw, X, Clock, Copy, Check } from "lucide-react";

interface StreamMessageProps {
  content: string;
  role: "user" | "assistant" | "system";
  timestamp?: string;
  isStreaming?: boolean;
  error?: string | null;
  onRetry?: () => void;
  onDismiss?: () => void;
  streamElapsed?: number;
}

function formatTimestamp(ts: string): string {
  try {
    const d = new Date(ts);
    if (Number.isNaN(d.getTime())) return ts;
    return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  } catch {
    return ts;
  }
}

function formatElapsed(seconds: number): string {
  if (seconds < 60) return `${seconds}s`;
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return `${m}m ${s}s`;
}

const components: Components = {
  pre: ({ children }) => (
    <pre className="my-2 overflow-x-auto rounded-[7px] border border-line bg-card p-3 font-mono text-xs leading-relaxed text-ink">
      {children}
    </pre>
  ),
  code: ({ className, children }) => {
    const isInline = !className;
    if (isInline) {
      return (
        <code className="rounded-[4px] bg-card px-1.5 py-0.5 font-mono text-[0.85em] text-ink">
          {children}
        </code>
      );
    }
    return <code className={cn("font-mono", className)}>{children}</code>;
  },
  h1: ({ children }) => <h1 className="mt-4 mb-2 text-base font-semibold text-ink">{children}</h1>,
  h2: ({ children }) => <h2 className="mt-4 mb-2 text-[15px] font-semibold text-ink">{children}</h2>,
  h3: ({ children }) => <h3 className="mt-3 mb-1.5 text-sm font-semibold text-ink">{children}</h3>,
  h4: ({ children }) => <h4 className="mt-3 mb-1 text-sm font-semibold text-ink">{children}</h4>,
  blockquote: ({ children }) => (
    <blockquote className="my-2 rounded-[7px] border border-line bg-card px-3 py-2 font-serif text-[13px] leading-relaxed text-sub">
      {children}
    </blockquote>
  ),
  strong: ({ children }) => <strong className="font-semibold text-ink">{children}</strong>,
  img: ({ src, alt }) => (
    // eslint-disable-next-line @next/next/no-img-element
    <img src={typeof src === "string" ? src : undefined} alt={alt || ""} className="my-2 max-w-full rounded-[7px] border border-line" />
  ),
  a: ({ href, children }) => (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      className="font-medium text-ink underline decoration-line decoration-2 underline-offset-2 hover:decoration-ink"
    >
      {children}
    </a>
  ),
  table: ({ children }) => (
    <div className="my-2 overflow-x-auto">
      <table className="w-full border-collapse text-xs">{children}</table>
    </div>
  ),
  td: ({ children }) => <td className="border border-line px-3 py-1.5 text-xs">{children}</td>,
  th: ({ children }) => <th className="border border-line px-3 py-1.5 text-left text-xs font-semibold">{children}</th>,
  li: ({ children }) => <li className="ml-4 text-sm">{children}</li>,
  ol: ({ children }) => <ol className="my-1 list-decimal ml-4">{children}</ol>,
  ul: ({ children }) => <ul className="my-1 list-disc ml-4">{children}</ul>,
  p: ({ children }) => <p className="my-1 first:mt-0 last:mb-0">{children}</p>,
  hr: () => <hr className="my-3 border-line" />,
};

export function StreamMessage({
  content,
  role,
  timestamp,
  isStreaming,
  error,
  onRetry,
  onDismiss,
  streamElapsed,
}: StreamMessageProps) {
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(content);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {}
  };

  const roleLabel = role === "user" ? "You" : role === "system" ? "System" : "Jarvis";

  if (error) {
    return (
      <div className="flex max-w-[90%] flex-col items-start mr-auto w-full sm:w-auto">
        <div className="w-full rounded-[10px] border border-bad/40 bg-raised p-4 text-sm leading-relaxed">
          <div className="flex items-start gap-3">
            <AlertCircle className="mt-0.5 h-4 w-4 flex-shrink-0 text-bad" aria-hidden="true" />
            <div className="min-w-0 flex-1">
              <span className="mb-1 block text-xs font-semibold text-bad">Error</span>
              <p className="text-xs leading-relaxed text-sub">{error}</p>
              <div className="mt-3 flex flex-wrap items-center gap-2">
                {onRetry && (
                  <button
                    onClick={onRetry}
                    className="inline-flex min-h-10 items-center gap-1.5 rounded-[7px] border border-line bg-raised px-3 text-xs font-medium text-ink transition-colors hover:bg-card"
                  >
                    <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                    Retry
                  </button>
                )}
                {onDismiss && (
                  <button
                    onClick={onDismiss}
                    className="inline-flex min-h-10 items-center rounded-[7px] px-3 text-xs font-medium text-sub transition-colors hover:bg-card hover:text-ink"
                  >
                    Dismiss
                  </button>
                )}
              </div>
            </div>
            {onDismiss && (
              <button
                onClick={onDismiss}
                aria-label="Dismiss error"
                className="grid h-10 w-10 flex-shrink-0 place-items-center rounded-[7px] text-sub transition-colors hover:bg-card hover:text-ink"
              >
                <X className="h-4 w-4" aria-hidden="true" />
              </button>
            )}
          </div>
        </div>
      </div>
    );
  }

  return (
    <div
      className={cn(
        "flex flex-col max-w-[88%]",
        role === "user" ? "ml-auto items-end" : "mr-auto items-start"
      )}
    >
      <div
        className={cn(
          "group relative px-4 py-3 text-sm leading-relaxed break-words",
          role === "user"
            ? "rounded-[10px] bg-card text-ink"
            : role === "system"
            ? "rounded-[10px] border border-line bg-card text-sub"
            : "w-fit max-w-full rounded-[10px] border border-line bg-raised text-ink"
        )}
      >
        {role === "user" ? (
          <p className="whitespace-pre-wrap">{content}</p>
        ) : (
          <ReactMarkdown components={components} remarkPlugins={[remarkGfm]}>
            {content || ""}
          </ReactMarkdown>
        )}

        {role === "assistant" && !isStreaming && content && (
          <button
            onClick={handleCopy}
            aria-label="Copy message"
            title="Copy message"
            className="absolute right-2 top-2 grid h-9 w-9 place-items-center rounded-[7px] border border-line bg-surface text-sub transition-opacity hover:text-ink focus-visible:opacity-100 sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100"
          >
            {copied ? (
              <Check className="h-3.5 w-3.5 text-good" aria-hidden="true" />
            ) : (
              <Copy className="h-3.5 w-3.5" aria-hidden="true" />
            )}
          </button>
        )}
        <span role="status" className="sr-only">
          {copied ? "Copied to clipboard" : ""}
        </span>

        {isStreaming && (
          <span className="mt-1 inline-flex items-center gap-2 font-mono text-[11px] text-hint">
            <span className="live-dot" aria-hidden="true" />
            {content ? "Working" : "Working…"}
          </span>
        )}
      </div>

      <div className="mt-1.5 flex items-center gap-2">
        {timestamp && (
          <span className="font-mono text-[10px] text-hint">
            {roleLabel} · {formatTimestamp(timestamp)}
          </span>
        )}
        {isStreaming && streamElapsed !== undefined && streamElapsed > 2 && (
          <span className="inline-flex items-center gap-1 font-mono text-[10px] text-hint">
            <Clock className="h-3 w-3" aria-hidden="true" />
            {formatElapsed(streamElapsed)}
          </span>
        )}
      </div>
    </div>
  );
}
