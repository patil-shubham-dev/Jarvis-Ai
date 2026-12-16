"""Scoped Notion MCP boundary.

Transport is injected so the backend does not invent an MCP server URL or
silently broaden workspace access. A desktop/app host can provide the actual
MCP caller while Jarvis enforces the product-level scope and result shape.
"""

from dataclasses import dataclass, field
from typing import Any, Awaitable, Callable, Dict, List, Optional
import json
import logging

import httpx

from .base import KnowledgeItem, KnowledgeSource, KnowledgeSourceStatus

logger = logging.getLogger(__name__)


MCPCall = Callable[[str, Dict[str, Any]], Awaitable[Dict[str, Any]]]


@dataclass
class NotionMCPConfig:
    allowed_page_ids: set[str] = field(default_factory=set)
    allowed_database_ids: set[str] = field(default_factory=set)
    allow_writes: bool = False
    search_tool: str = "notion-search"
    get_tool: str = "notion-fetch"
    preview_write_tool: str = "notion-preview-write"


class StreamableHTTPMCPCaller:
    """Small MCP Streamable HTTP caller for tool-shaped knowledge adapters.

    The caller intentionally exposes only ``tools/call``. It does not discover
    or execute arbitrary tools, and every request carries the configured bearer
    token. Tool names are configuration, not model input.
    """

    def __init__(self, endpoint: str, token: str, timeout: float = 60.0):
        if not endpoint.startswith(("https://", "http://")):
            raise ValueError("MCP endpoint must use http or https")
        self.endpoint = endpoint
        self.token = token
        self.timeout = timeout
        self._request_id = 0
        self._initialized = False
        self._session_id: Optional[str] = None

    async def __call__(self, method: str, payload: Dict[str, Any]) -> Dict[str, Any]:
        tool_name = payload.pop("tool_name", None)
        if not tool_name:
            raise ValueError("MCP tool_name is required")
        await self._ensure_initialized()
        self._request_id += 1
        body = {
            "jsonrpc": "2.0",
            "id": self._request_id,
            "method": "tools/call",
            "params": {"name": tool_name, "arguments": payload},
        }
        response = await self._post(body)
        if "error" in response:
            raise RuntimeError(str(response["error"]))
        result = response.get("result", {})
        if result.get("isError"):
            raise RuntimeError(self._result_text(result))
        return self._unwrap_result(result)

    async def _ensure_initialized(self) -> None:
        if self._initialized:
            return
        self._request_id += 1
        response = await self._post({
            "jsonrpc": "2.0",
            "id": self._request_id,
            "method": "initialize",
            "params": {
                "protocolVersion": "2025-11-25",
                "capabilities": {},
                "clientInfo": {"name": "jarvis-ai", "version": "4.1.0"},
            },
        })
        if "error" in response:
            raise RuntimeError(str(response["error"]))
        self._session_id = response.get("_session_id") or self._session_id
        self._initialized = True
        # Older MCP servers expect this notification after initialize.
        try:
            await self._post({"jsonrpc": "2.0", "method": "notifications/initialized", "params": {}})
        except Exception:
            logger.debug("MCP initialized notification was not accepted", exc_info=True)

    async def _post(self, body: Dict[str, Any]) -> Dict[str, Any]:
        headers = {
            "Authorization": f"Bearer {self.token}",
            "Accept": "application/json, text/event-stream",
            "Content-Type": "application/json",
        }
        if self._session_id:
            headers["Mcp-Session-Id"] = self._session_id
        async with httpx.AsyncClient(timeout=self.timeout, follow_redirects=False) as client:
            response = await client.post(self.endpoint, headers=headers, json=body)
        response.raise_for_status()
        session_id = response.headers.get("Mcp-Session-Id")
        if session_id:
            self._session_id = session_id
        if "text/event-stream" in response.headers.get("content-type", ""):
            return self._parse_sse(response.text)
        return response.json()

    @staticmethod
    def _parse_sse(value: str) -> Dict[str, Any]:
        for line in value.splitlines():
            if line.startswith("data:"):
                return json.loads(line[5:].strip())
        raise RuntimeError("MCP stream contained no JSON data event")

    @staticmethod
    def _result_text(result: Dict[str, Any]) -> str:
        return " ".join(str(item.get("text", "")) for item in result.get("content", [])).strip()

    @staticmethod
    def _unwrap_result(result: Dict[str, Any]) -> Dict[str, Any]:
        structured = result.get("structuredContent")
        if isinstance(structured, dict):
            return structured
        return {"results": result.get("content", [])}


class ScopedNotionMCPSource(KnowledgeSource):
    name = "notion_mcp"

    def __init__(self, call: Optional[MCPCall] = None, config: Optional[NotionMCPConfig] = None):
        self._call = call
        self.config = config or NotionMCPConfig()
        self._status = (
            KnowledgeSourceStatus.READY if call is not None else KnowledgeSourceStatus.DISCONNECTED
        )

    @property
    def status(self) -> KnowledgeSourceStatus:
        return self._status

    def _scope(self) -> Dict[str, Any]:
        return {
            "page_ids": sorted(self.config.allowed_page_ids),
            "database_ids": sorted(self.config.allowed_database_ids),
        }

    async def search(self, query: str, limit: int = 5) -> List[KnowledgeItem]:
        if not self._call:
            return []
        payload = {"query": query, "limit": min(max(limit, 1), 25), "scope": self._scope()}
        payload["tool_name"] = self.config.search_tool
        response = await self._call("tools/call", payload)
        return [self._item(row) for row in response.get("results", []) if self._is_allowed(row)]

    async def get(self, item_id: str) -> KnowledgeItem | None:
        if not self._call or not self._is_allowed_id(item_id):
            return None
        response = await self._call("tools/call", {
            "tool_name": self.config.get_tool,
            "id": item_id,
            "scope": self._scope(),
        })
        row = response.get("result")
        return self._item(row) if row and self._is_allowed(row) else None

    async def preview_write(self, item_id: str, changes: Dict[str, Any]) -> Dict[str, Any]:
        if not self._call:
            return {"allowed": False, "reason": "Notion MCP is disconnected"}
        if not self.config.allow_writes:
            return {"allowed": False, "reason": "Notion writes are disabled"}
        if not self._is_allowed_id(item_id):
            return {"allowed": False, "reason": "Item is outside the approved Notion scope"}
        response = await self._call("tools/call", {
            "tool_name": self.config.preview_write_tool,
            "id": item_id,
            "changes": changes,
            "scope": self._scope(),
        })
        return {"allowed": True, "preview": response}

    def _is_allowed_id(self, item_id: str) -> bool:
        return item_id in self.config.allowed_page_ids or item_id in self.config.allowed_database_ids

    def _is_allowed(self, row: Dict[str, Any]) -> bool:
        return self._is_allowed_id(str(row.get("id", "")))

    @staticmethod
    def _item(row: Dict[str, Any]) -> KnowledgeItem:
        return KnowledgeItem(
            id=str(row.get("id", "")),
            title=str(row.get("title", "")),
            text=str(row.get("text", "")),
            source="notion",
            source_url=str(row.get("url", "")),
            category=str(row.get("category", "knowledge")),
            confidence=float(row.get("confidence", 1.0)),
            sensitivity=str(row.get("sensitivity", "normal")),
            metadata=dict(row.get("metadata", {})),
        )
