"""Anthropic Messages API."""

from __future__ import annotations

import json
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.providers.adapters.base import ANTHROPIC_VERSION, build_headers
from app.providers.types import ChatRequest, ProviderError


class AnthropicAdapter:
    protocol = "anthropic"

    def __init__(self, client: httpx.AsyncClient) -> None:
        self._client = client

    def _url(self, request: ChatRequest) -> str:
        return f"{request.base_url.rstrip('/')}/messages"

    def _headers(self, request: ChatRequest) -> dict[str, str]:
        headers = build_headers(request)
        headers.setdefault("anthropic-version", ANTHROPIC_VERSION)
        return headers

    def _body(self, request: ChatRequest, *, stream: bool) -> dict[str, Any]:
        system_parts = [
            str(message.get("content", ""))
            for message in request.messages
            if message.get("role") == "system"
        ]
        messages = [
            message
            for message in request.messages
            if message.get("role") != "system"
        ]
        body: dict[str, Any] = {
            "model": request.model,
            "max_tokens": 4096,
            "messages": messages,
        }
        if system_parts:
            body["system"] = "\n\n".join(system_parts)
        if stream:
            body["stream"] = True
        return body

    async def stream(self, request: ChatRequest) -> AsyncIterator[str]:
        async with self._client.stream(
            "POST",
            self._url(request),
            headers=self._headers(request),
            json=self._body(request, stream=True),
        ) as response:
            if response.status_code != 200:
                body = (await response.aread()).decode(errors="replace")[:500]
                raise ProviderError(
                    f"Anthropic returned status {response.status_code}: {body}",
                    provider=request.provider,
                    status_code=response.status_code,
                )
            async for line in response.aiter_lines():
                if not line.startswith("data: "):
                    continue
                payload = line[6:].strip()
                try:
                    chunk = json.loads(payload)
                except json.JSONDecodeError:
                    continue
                if chunk.get("type") != "content_block_delta":
                    continue
                text = (chunk.get("delta") or {}).get("text") or ""
                if text:
                    yield text

    async def complete(self, request: ChatRequest) -> dict[str, Any]:
        response = await self._client.post(
            self._url(request),
            headers=self._headers(request),
            json=self._body(request, stream=False),
        )
        if response.status_code != 200:
            raise ProviderError(
                f"Anthropic returned status {response.status_code}: "
                f"{response.text[:500]}",
                provider=request.provider,
                status_code=response.status_code,
            )
        try:
            return response.json()
        except ValueError as exc:
            raise ProviderError(
                "Anthropic returned invalid JSON",
                provider=request.provider,
            ) from exc

    def extract_text(self, response: dict[str, Any]) -> str:
        blocks = response.get("content") or []
        return "".join(
            block.get("text", "")
            for block in blocks
            if isinstance(block, dict) and block.get("type") == "text"
        )
