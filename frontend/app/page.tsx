"use client";

import { useState, useEffect, useRef, useCallback } from "react";
import { Orb } from "@/components/Orb";
import { EdgeGlow } from "@/components/EdgeGlow";
import { StreamMessage } from "@/components/StreamMessage";
import { MemoryExplorer } from "@/components/MemoryExplorer";
import { ActionTimeline } from "@/components/ActionTimeline";
import { AgentThoughtView } from "@/components/AgentThoughtView";
import { ToolCallView } from "@/components/ToolCallView";
import { useWS } from "@/hooks/WebSocketContext";
import type { WSMessage } from "@/hooks/useWebSocket";
import {
  Send, Mic, Settings, MessageSquare,
  Trash2, ChevronDown, WifiOff, Clock,
  Loader,
} from "lucide-react";
import { useRouter } from "next/navigation";
import { cn } from "@/lib/utils";

interface AgentThought {
  agent: string;
  content: string;
  type?: string;
}

interface ToolCall {
  id: string;
  tool: string;
  status: "pending" | "running" | "success" | "failed";
  args?: string;
  result?: string;
  duration_ms?: number;
}

interface DisplayMessage {
  id: string;
  role: "user" | "assistant" | "system";
  content: string;
  timestamp?: string;
  isStreaming?: boolean;
  error?: string | null;
}

interface StreamMetrics {
  tokenCount: number;
  elapsedSeconds: number;
}

const SUGGESTIONS = ["Hello!", "What can you do?", "Search the web", "Set a reminder"];

let msgCounter = 0;
function nextId() { return `msg_${++msgCounter}_${Date.now()}`; }

export default function Home() {
  const router = useRouter();
  const { socket, isConnected, hasConnected, timelineSteps, send, subscribe, clearMessages, pendingCount } = useWS();
  const [displayMessages, setDisplayMessages] = useState<DisplayMessage[]>([]);
  const [input, setInput] = useState("");
  const [state, setState] = useState<"idle" | "thinking" | "listening" | "speaking">("idle");
  const [isChatOpen, setIsChatOpen] = useState(false);
  const [showTimeline, setShowTimeline] = useState(false);
  const [agentThoughts, setAgentThoughts] = useState<AgentThought[]>([]);
  const [toolCalls, setToolCalls] = useState<ToolCall[]>([]);
  const [showScrollBtn, setShowScrollBtn] = useState(false);
  const [streamMetrics, setStreamMetrics] = useState<StreamMetrics>({ tokenCount: 0, elapsedSeconds: 0 });
  const [lastSentText, setLastSentText] = useState("");
  const showReconnecting = !isConnected && hasConnected;
  const scrollRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const streamBufferRef = useRef<string>("");
  const streamTimerRef = useRef<ReturnType<typeof setInterval> | null>(null);

  const scrollToBottom = useCallback((force = false) => {
    if (scrollRef.current) {
      const el = scrollRef.current;
      const dist = el.scrollHeight - el.scrollTop - el.clientHeight;
      if (force || dist < 120) {
        el.scrollTo({ top: el.scrollHeight, behavior: "smooth" });
      }
    }
  }, []);

  useEffect(() => { scrollToBottom(); }, [displayMessages, scrollToBottom]);

  const handleScroll = useCallback(() => {
    if (scrollRef.current) {
      const el = scrollRef.current;
      const dist = el.scrollHeight - el.scrollTop - el.clientHeight;
      setShowScrollBtn(dist > 150);
    }
  }, []);

  // Manage stream metrics timer
  const startStreamTimer = useCallback(() => {
    setStreamMetrics({ tokenCount: 0, elapsedSeconds: 0 });
    if (streamTimerRef.current) clearInterval(streamTimerRef.current);
    const start = Date.now();
    streamTimerRef.current = setInterval(() => {
      const elapsed = Math.floor((Date.now() - start) / 1000);
      setStreamMetrics((prev) => ({ ...prev, elapsedSeconds: elapsed }));
    }, 1000);
  }, []);

  const stopStreamTimer = useCallback(() => {
    if (streamTimerRef.current) {
      clearInterval(streamTimerRef.current);
      streamTimerRef.current = null;
    }
  }, []);

  const handleSocketMessage = useCallback((lastMsg: WSMessage) => {
    switch (lastMsg.type) {
      case "user_message":
        setDisplayMessages((prev) => [
          ...prev,
          { id: nextId(), role: "user", content: lastMsg.content || "", timestamp: lastMsg.timestamp },
        ]);
        break;

      case "thought":
        setState("thinking");
        setAgentThoughts((prev) => [
          ...prev,
          { agent: lastMsg.agent || "orchestrator", content: lastMsg.content || "", type: "reasoning" },
        ]);
        break;

      case "plan":
        setShowTimeline(true);
        break;

      case "step_started":
        setState("thinking");
        break;

      case "tool": {
        const tool = lastMsg.tool;
        if (tool) {
          const toolStatus: ToolCall["status"] =
            lastMsg.status === "pending" || lastMsg.status === "running" || lastMsg.status === "failed"
              ? lastMsg.status
              : "success";
          setToolCalls((prev) => [
            ...prev,
            {
              id: `tool_${Date.now()}`,
              tool,
              status: toolStatus,
              args: lastMsg.args ? JSON.stringify(lastMsg.args).slice(0, 100) : undefined,
              result: lastMsg.result ? String(lastMsg.result).slice(0, 100) : undefined,
              duration_ms: lastMsg.duration_ms,
            },
          ]);
        }
        break;
      }

      case "stream_token": {
        const token = lastMsg.content || "";
        streamBufferRef.current += token;
        setStreamMetrics((prev) => ({ ...prev, tokenCount: prev.tokenCount + 1 }));
        setDisplayMessages((prev) => {
          if (prev.length > 0 && prev[prev.length - 1].isStreaming) {
            const updated = [...prev];
            const last = updated[updated.length - 1];
            updated[updated.length - 1] = {
              ...last,
              content: last.content + token,
            };
            return updated;
          }
          return prev;
        });
        break;
      }

      case "stream_start": {
        streamBufferRef.current = "";
        setStreamMetrics({ tokenCount: 0, elapsedSeconds: 0 });
        startStreamTimer();
        setDisplayMessages((prev) => {
          if (prev.some((m) => m.isStreaming)) return prev;
          return [
            ...prev,
            { id: nextId(), role: "assistant", content: "", isStreaming: true, timestamp: lastMsg.timestamp },
          ];
        });
        setState("speaking");
        setIsChatOpen(true);
        break;
      }

      case "stream_end": {
        streamBufferRef.current = "";
        stopStreamTimer();
        setDisplayMessages((prev) => {
          if (prev.length > 0 && prev[prev.length - 1].isStreaming) {
            const updated = [...prev];
            const last = updated[updated.length - 1];
            updated[updated.length - 1] = {
              ...last,
              isStreaming: false,
              timestamp: lastMsg.timestamp || last.timestamp,
            };
            return updated;
          }
          return prev;
        });
        setTimeout(() => { setState("idle"); setShowTimeline(false); }, 800);
        break;
      }

      case "message":
        if (lastMsg.content) {
          stopStreamTimer();
          setDisplayMessages((prev) => [
            ...prev,
            { id: nextId(), role: "assistant", content: lastMsg.content ?? "", timestamp: lastMsg.timestamp },
          ]);
          setState("speaking");
          setIsChatOpen(true);
          setTimeout(() => { setState("idle"); setShowTimeline(false); }, 1500);
        }
        break;

      case "error": {
        stopStreamTimer();
        setDisplayMessages((prev) => {
          const lastDisplay = prev[prev.length - 1];
          if (lastDisplay?.isStreaming) {
            const updated = [...prev];
            const last = updated[updated.length - 1];
            updated[updated.length - 1] = {
              ...last,
              isStreaming: false,
              error: lastMsg.content || "Stream failed",
            };
            return updated;
          }
          return [
            ...prev,
            { id: nextId(), role: "system", content: "", error: lastMsg.content || "An error occurred" },
          ];
        });
        setState("idle");
        setShowTimeline(false);
        break;
      }
    }
  }, [startStreamTimer, stopStreamTimer]);

  useEffect(() => subscribe(handleSocketMessage), [subscribe, handleSocketMessage]);

  // Cleanup timer on unmount
  useEffect(() => {
    return () => {
      if (streamTimerRef.current) clearInterval(streamTimerRef.current);
    };
  }, []);

  const handleSend = () => {
    const text = input.trim();
    if (!text) return;

    if (!isConnected || !socket) {
      setDisplayMessages((prev) => [
        ...prev,
        {
          id: nextId(),
          role: "system",
          content: "",
          error: "Cannot send message: not connected to server. Please check that the backend is running.",
        },
      ]);
      return;
    }

    setLastSentText(text);
    send({ text });
    setInput("");
    setState("thinking");
    setStreamMetrics({ tokenCount: 0, elapsedSeconds: 0 });
    if (!isChatOpen) setIsChatOpen(true);
  };

  const handleRetry = useCallback(() => {
    if (lastSentText) {
      send({ text: lastSentText });
      setState("thinking");
      setStreamMetrics({ tokenCount: 0, elapsedSeconds: 0 });
    }
  }, [lastSentText, send]);

  const handleDismissError = useCallback((msgId: string) => {
    setDisplayMessages((prev) => prev.filter((m) => m.id !== msgId));
  }, []);

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      handleSend();
    }
  };

  const clearConversation = () => {
    setDisplayMessages([]);
    clearMessages();
  };

  // Compute streaming progress for UI
  const streamingProgress = streamMetrics.tokenCount > 0
    ? Math.min(streamMetrics.tokenCount / 200, 1)
    : 0;

  const sendEnabled = Boolean(input.trim()) && isConnected && state !== "thinking";
  const isActive = state !== "idle";

  return (
    <main className="relative flex min-h-dvh flex-col bg-paper font-sans text-ink safe-area">
      <EdgeGlow
        active={isActive}
        type={state === "thinking" ? "thinking" : state === "speaking" ? "executing" : state === "listening" ? "listening" : "idle"}
      />

      <MemoryExplorer />
      <ActionTimeline steps={timelineSteps} visible={showTimeline} />
      <AgentThoughtView thoughts={agentThoughts} visible={agentThoughts.length > 0} />
      <ToolCallView calls={toolCalls} visible={toolCalls.length > 0} />

      {/* Reconnection banner */}
      {showReconnecting && !isConnected && (
        <div
          role="status"
          className="absolute top-0 left-0 right-0 z-50 flex items-center justify-center gap-2 border-b border-bad/30 bg-raised px-4 py-2"
        >
          <Loader className="h-3.5 w-3.5 text-bad" aria-hidden="true" />
          <span className="text-xs font-medium text-bad">
            Connection lost — reconnecting…
          </span>
        </div>
      )}

      <header className="relative z-20 flex w-full items-center justify-between gap-3 px-4 py-3 sm:px-6">
        <div className="flex items-center gap-3">
          <div
            aria-hidden="true"
            className="grid h-10 w-10 place-items-center rounded-full border border-line bg-raised font-serif text-base text-ink"
          >
            J
          </div>
          <div>
            <div className="flex items-baseline gap-2">
              <span className="text-sm font-semibold text-ink">Jarvis</span>
              <span className="font-mono text-[10px] text-hint">v4.1</span>
            </div>
            <div className="flex items-center gap-1.5 font-mono text-[10px] text-sub">
              {isConnected ? (
                isActive ? (
                  <span className="live-dot" aria-hidden="true" />
                ) : (
                  <span className="h-[7px] w-[7px] rounded-full bg-accent" aria-hidden="true" />
                )
              ) : (
                <span className="h-[7px] w-[7px] rounded-full bg-bad" aria-hidden="true" />
              )}
              {isConnected ? "Connected" : showReconnecting ? "Reconnecting" : "Offline"}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-2">
          {pendingCount > 0 && (
            <span className="inline-flex min-h-9 items-center gap-1.5 rounded-[7px] border border-line bg-raised px-2.5 font-mono text-[10px] text-warn">
              <Clock className="h-3 w-3" aria-hidden="true" />
              {pendingCount} pending
            </span>
          )}
          {displayMessages.length > 0 && (
            <button
              onClick={clearConversation}
              aria-label="Clear chat"
              title="Clear chat"
              className="grid h-12 w-12 place-items-center rounded-[7px] border border-line bg-raised text-sub transition-colors hover:bg-card hover:text-ink"
            >
              <Trash2 className="h-4 w-4" aria-hidden="true" />
            </button>
          )}
          <button
            onClick={() => router.push("/settings")}
            aria-label="Open settings"
            title="Settings"
            className="grid h-12 w-12 place-items-center rounded-[7px] border border-line bg-raised text-sub transition-colors hover:bg-card hover:text-ink"
          >
            <Settings className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      </header>

      <section className="relative z-10 flex flex-1 flex-col items-center justify-center px-4 pb-4 pt-2 text-center">
        <Orb state={state} />

        <div className="mt-6 max-w-md">
          <h1 className="font-serif text-[26px] leading-tight text-ink sm:text-[30px]">
            {state === "idle" && (isConnected ? "What should we get done?" : "Waiting for the server")}
            {state === "thinking" && "Working on it…"}
            {state === "listening" && "Listening"}
            {state === "speaking" && "Jarvis is answering"}
          </h1>
          <p className="mt-2 font-mono text-[11px] leading-relaxed text-hint">
            {state === "idle" && (isConnected ? "Ask anything or start a task." : "Start the backend to connect.")}
            {state === "thinking" && "Planning the next step."}
            {state === "listening" && "Speak when ready."}
            {state === "speaking" &&
              (streamMetrics.tokenCount > 0
                ? `${streamMetrics.tokenCount} tokens · ${streamMetrics.elapsedSeconds}s`
                : "Composing the response.")}
          </p>
        </div>

        {!isChatOpen && (
          <div className="mt-8 flex flex-wrap items-center justify-center gap-3">
            <button
              onClick={() => setIsChatOpen(true)}
              className="inline-flex min-h-12 items-center gap-2 rounded-[7px] border border-line bg-raised px-5 text-sm font-medium text-ink transition-colors hover:bg-card"
            >
              <MessageSquare className="h-4 w-4" aria-hidden="true" />
              Open chat
            </button>

            <button
              onClick={() => setState(state === "listening" ? "idle" : "listening")}
              aria-pressed={state === "listening"}
              className="inline-flex min-h-12 items-center gap-2 rounded-[7px] bg-ink px-5 text-sm font-medium text-paper transition-opacity hover:opacity-90"
            >
              <Mic className="h-4 w-4" aria-hidden="true" />
              {state === "listening" ? "Stop listening" : "Talk to Jarvis"}
            </button>
          </div>
        )}
      </section>

      {isChatOpen && (
        <section
          aria-label="Conversation"
          className="fixed inset-0 z-40 flex flex-col bg-paper font-sans text-ink"
        >
          <div className="flex items-center justify-between gap-3 border-b border-line px-3 py-2 sm:px-6">
            <div className="flex items-center gap-2">
              <button
                onClick={() => setIsChatOpen(false)}
                aria-label="Close conversation"
                title="Close conversation"
                className="grid h-12 w-12 place-items-center rounded-[7px] text-sub transition-colors hover:bg-card hover:text-ink"
              >
                <ChevronDown className="h-5 w-5" aria-hidden="true" />
              </button>
              <div>
                <div className="flex items-center gap-2">
                  <h2 className="text-sm font-semibold text-ink">Conversation</h2>
                  {isConnected ? (
                    <span className="h-[7px] w-[7px] rounded-full bg-accent" aria-hidden="true" />
                  ) : (
                    <span className="h-[7px] w-[7px] rounded-full bg-bad" aria-hidden="true" />
                  )}
                </div>
                <p className="font-mono text-[10px] text-hint">
                  {isConnected ? "Connected" : showReconnecting ? "Reconnecting" : "Offline"}
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2">
              {state === "speaking" && streamMetrics.tokenCount > 0 && (
                <span className="hidden items-center gap-1.5 font-mono text-[10px] text-hint sm:inline-flex">
                  <span className="live-dot" aria-hidden="true" />
                  {streamMetrics.tokenCount} tokens
                </span>
              )}
              <button
                onClick={clearConversation}
                aria-label="Clear conversation"
                title="Clear conversation"
                className="grid h-12 w-12 place-items-center rounded-[7px] text-sub transition-colors hover:bg-card hover:text-ink"
              >
                <Trash2 className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
          </div>

          {state === "speaking" && streamingProgress > 0 && (
            <div className="h-0.5 w-full bg-card" aria-hidden="true">
              <div
                className="h-full bg-accent transition-[width] duration-300"
                style={{ width: `${Math.min(streamingProgress * 100, 100)}%` }}
              />
            </div>
          )}

          <div
            ref={scrollRef}
            onScroll={handleScroll}
            className="custom-scrollbar flex-1 overflow-y-auto px-4 py-5 sm:px-6"
          >
            <div className="mx-auto flex max-w-3xl flex-col gap-4">
              {displayMessages.length === 0 && (
                <div className="flex min-h-[50vh] flex-col items-center justify-center px-4 text-center">
                  <h3 className="font-serif text-2xl text-ink">Start with a question or a task.</h3>
                  <p className="mt-2 max-w-sm text-sm leading-relaxed text-sub">
                    Jarvis can search, plan steps, and use tools. You approve anything sensitive.
                  </p>
                  <div className="mt-6 flex flex-wrap justify-center gap-2">
                    {SUGGESTIONS.map((s) => (
                      <button
                        key={s}
                        onClick={() => { setInput(s); inputRef.current?.focus(); }}
                        className="min-h-10 rounded-[7px] border border-line bg-raised px-3 text-xs font-medium text-sub transition-colors hover:bg-card hover:text-ink"
                      >
                        {s}
                      </button>
                    ))}
                  </div>
                </div>
              )}

              {displayMessages.map((msg) => (
                <StreamMessage
                  key={msg.id}
                  content={msg.content}
                  role={msg.role}
                  timestamp={msg.timestamp}
                  isStreaming={msg.isStreaming}
                  error={msg.error}
                  onRetry={msg.error ? handleRetry : undefined}
                  onDismiss={msg.error ? () => handleDismissError(msg.id) : undefined}
                  streamElapsed={msg.isStreaming ? streamMetrics.elapsedSeconds : undefined}
                />
              ))}
            </div>
          </div>

          {showScrollBtn && (
            <button
              onClick={() => scrollToBottom(true)}
              aria-label="Scroll to latest message"
              className="absolute bottom-32 right-4 z-10 grid h-11 w-11 place-items-center rounded-full border border-line bg-raised text-sub shadow-[0_2px_10px_rgba(32,29,24,0.10)] transition-colors hover:text-ink sm:right-6"
            >
              <ChevronDown className="h-4 w-4" aria-hidden="true" />
            </button>
          )}

          <div className="border-t border-line bg-paper px-4 py-3 sm:px-6 sm:py-4">
            <div className="mx-auto max-w-3xl">
              <div className="flex items-end gap-1.5 rounded-[10px] border border-line bg-raised p-1.5">
                <input
                  ref={inputRef}
                  type="text"
                  value={input}
                  onChange={(e) => setInput(e.target.value)}
                  onKeyDown={handleKeyDown}
                  aria-label="Message Jarvis"
                  placeholder={
                    !isConnected
                      ? "Reconnecting…"
                      : state === "thinking"
                      ? "Waiting for response…"
                      : "Ask Jarvis anything…"
                  }
                  disabled={!isConnected || state === "thinking"}
                  className="min-h-12 flex-1 rounded-[7px] bg-transparent px-3 text-sm text-ink placeholder:text-hint disabled:opacity-60"
                />
                <button
                  onClick={() => setState(state === "listening" ? "idle" : "listening")}
                  aria-label={state === "listening" ? "Stop listening" : "Start listening"}
                  aria-pressed={state === "listening"}
                  className={cn(
                    "grid h-12 w-12 flex-shrink-0 place-items-center rounded-[7px] transition-colors",
                    state === "listening"
                      ? "bg-card text-ink"
                      : "text-sub hover:bg-card hover:text-ink"
                  )}
                >
                  <Mic className="h-4 w-4" aria-hidden="true" />
                </button>
                <button
                  onClick={handleSend}
                  disabled={!sendEnabled}
                  aria-label="Send message"
                  className={cn(
                    "grid h-12 w-12 flex-shrink-0 place-items-center rounded-[7px] transition-colors",
                    sendEnabled
                      ? "bg-ink text-paper hover:opacity-90"
                      : "bg-card text-hint"
                  )}
                >
                  {state === "thinking" ? (
                    <Loader className="h-4 w-4" aria-hidden="true" />
                  ) : (
                    <Send className="h-4 w-4" aria-hidden="true" />
                  )}
                </button>
              </div>
              <div className="mt-2 flex items-center justify-between px-1 font-mono text-[10px] text-hint">
                <span className="flex items-center gap-3">
                  {!isConnected && (
                    <span className="inline-flex items-center gap-1 text-bad">
                      <WifiOff className="h-3 w-3" aria-hidden="true" />
                      Offline
                    </span>
                  )}
                  {pendingCount > 0 && (
                    <span className="inline-flex items-center gap-1 text-warn">
                      <Clock className="h-3 w-3" aria-hidden="true" />
                      {pendingCount} pending
                    </span>
                  )}
                  {isConnected && pendingCount === 0 && <span>Ready</span>}
                </span>
                <span>Enter to send</span>
              </div>
            </div>
          </div>
        </section>
      )}
    </main>
  );
}
