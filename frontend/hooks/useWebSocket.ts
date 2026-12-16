"use client";

import { useState, useEffect, useRef, useCallback } from "react";

export interface PlanStepPayload {
  id?: string;
  description?: string;
  step?: string;
}

export interface WSMessage {
  type: string;
  content?: string;
  timestamp?: string;
  done?: boolean;
  agent?: string;
  tool?: string;
  status?: string;
  args?: unknown;
  result?: unknown;
  duration_ms?: number;
  step_id?: string;
  steps?: PlanStepPayload[];
  [key: string]: unknown;
}

export type WSMessageListener = (message: WSMessage) => void;

export interface WSOutgoingMessage {
  text?: string;
  action?: string;
  api_key?: string;
  model?: string;
  [key: string]: unknown;
}

export interface TimelineStep {
  id: string;
  description: string;
  status: "pending" | "running" | "success" | "failed";
  timestamp?: string;
}

interface UseWebSocketReturn {
  socket: WebSocket | null;
  isConnected: boolean;
  hasConnected: boolean;
  messages: WSMessage[];
  timelineSteps: TimelineStep[];
  send: (data: WSOutgoingMessage) => void;
  subscribe: (listener: WSMessageListener) => () => void;
  clearMessages: () => void;
  refreshCreds: () => void;
  pendingCount: number;
}

const MAX_MESSAGES = 500;
const MAX_RECONNECT_DELAY = 30000;
const BASE_RECONNECT_DELAY = 1000;

function jitter(delay: number): number {
  return delay + Math.random() * delay * 0.5;
}

function getStoredCreds(): { apiKey: string; model: string } {
  if (typeof window === "undefined") return { apiKey: "", model: "" };
  try {
    return {
      apiKey: sessionStorage.getItem("jarvis_api_key") || "",
      model: sessionStorage.getItem("jarvis_model") || "",
    };
  } catch {
    return { apiKey: "", model: "" };
  }
}

export function useWebSocket(url: string = "ws://localhost:8000/ws/chat"): UseWebSocketReturn {
  const [socket, setSocket] = useState<WebSocket | null>(null);
  const [isConnected, setIsConnected] = useState(false);
  const [hasConnected, setHasConnected] = useState(false);
  const [messages, setMessages] = useState<WSMessage[]>([]);
  const [timelineSteps, setTimelineSteps] = useState<TimelineStep[]>([]);
  const [pendingCount, setPendingCount] = useState(0);
  const wsRef = useRef<WebSocket | null>(null);
  const reconnectTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const connectRef = useRef<() => void>(() => {});
  const listenersRef = useRef<Set<WSMessageListener>>(new Set());
  const retryCount = useRef(0);
  const mountedRef = useRef(true);
  const pendingMessages = useRef<WSOutgoingMessage[]>([]);

  const connect = useCallback(() => {
    if (wsRef.current?.readyState === WebSocket.OPEN) return;
    if (!mountedRef.current) return;

    const ws = new WebSocket(url);
    const currentRetry = retryCount.current;
    let pingInterval: ReturnType<typeof setInterval> | undefined;

    ws.onopen = () => {
      if (!mountedRef.current) { ws.close(); return; }
      retryCount.current = 0;
      setIsConnected(true);
      setHasConnected(true);
      wsRef.current = ws;
      setSocket(ws);
      setPendingCount(0);

      pingInterval = setInterval(() => {
        if (ws.readyState === WebSocket.OPEN) {
          ws.send(JSON.stringify({ action: "ping" }));
        }
      }, 25000);

      while (pendingMessages.current.length > 0) {
        const msg = pendingMessages.current.shift();
        if (msg) ws.send(JSON.stringify(msg));
      }
      setPendingCount(0);
    };

    ws.onmessage = (event) => {
      if (!mountedRef.current) return;
      try {
        const data = JSON.parse(event.data) as WSMessage;
        if (data.type === "pong") return;

        setMessages((prev) => {
          const updated = [...prev, data];
          return updated.length > MAX_MESSAGES
            ? updated.slice(updated.length - MAX_MESSAGES)
            : updated;
        });

        if (data.type === "plan" && Array.isArray(data.steps)) {
          setTimelineSteps(
            data.steps.map((s, i) => ({
              id: s.id || `step_${i}`,
              description: s.description || s.step || `Step ${i + 1}`,
              status: "pending" as const,
            }))
          );
        } else if (data.type === "step_started") {
          setTimelineSteps((prev) =>
            prev.map((s) => s.id === data.step_id ? { ...s, status: "running" as const } : s)
          );
        } else if (data.type === "step_completed") {
          setTimelineSteps((prev) =>
            prev.map((s) =>
              s.id === data.step_id
                ? { ...s, status: (data.status === "completed" ? "success" : "failed") as "success" | "failed", timestamp: new Date().toLocaleTimeString() }
                : s
            )
          );
        }

        for (const listener of listenersRef.current) {
          try {
            listener(data);
          } catch (listenerError) {
            console.error("[WS] Message listener error:", listenerError);
          }
        }
      } catch (e) {
        if (mountedRef.current) console.error("[WS] Parse error:", e);
      }
    };

    ws.onclose = () => {
      if (pingInterval) clearInterval(pingInterval);
      if (!mountedRef.current) return;
      setIsConnected(false);
      setSocket(null);
      wsRef.current = null;

      const delay = jitter(Math.min(BASE_RECONNECT_DELAY * Math.pow(2, currentRetry), MAX_RECONNECT_DELAY));
      retryCount.current = currentRetry + 1;
      reconnectTimer.current = setTimeout(() => connectRef.current(), delay);
    };

    ws.onerror = () => { ws.close(); };
  }, [url]);

  useEffect(() => {
    connectRef.current = connect;
    mountedRef.current = true;
    connect();
    return () => {
      mountedRef.current = false;
      if (reconnectTimer.current) clearTimeout(reconnectTimer.current);
      if (wsRef.current) {
        const ws = wsRef.current;
        ws.onopen = null;
        ws.onmessage = null;
        ws.onclose = null;
        ws.onerror = null;
        ws.close();
        wsRef.current = null;
      }
      setMessages([]);
      setTimelineSteps([]);
      setPendingCount(0);
      setIsConnected(false);
    };
  }, [connect]);

  const send = useCallback((data: WSOutgoingMessage) => {
    const { apiKey, model } = getStoredCreds();
    const payload: WSOutgoingMessage = { ...data };
    if (apiKey) payload.api_key = apiKey;
    if (model) payload.model = model;

    if (wsRef.current?.readyState === WebSocket.OPEN) {
      wsRef.current.send(JSON.stringify(payload));
    } else {
      pendingMessages.current.push(payload);
      setPendingCount(pendingMessages.current.length);
    }
  }, []);

  const subscribe = useCallback((listener: WSMessageListener) => {
    listenersRef.current.add(listener);
    return () => {
      listenersRef.current.delete(listener);
    };
  }, []);

  const clearMessages = useCallback(() => {
    setMessages([]);
    setTimelineSteps([]);
  }, []);

  const refreshCreds = useCallback(() => {
    // Force re-read of sessionStorage on next send
    getStoredCreds();
  }, []);

  return {
    socket,
    isConnected,
    hasConnected,
    messages,
    timelineSteps,
    send,
    subscribe,
    clearMessages,
    refreshCreds,
    pendingCount,
  };
}
