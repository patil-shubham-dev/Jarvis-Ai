"""OpenAI-compatible chat completions."""

from __future__ import annotations

import json
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.providers.adapters.base import build_headers
from app.providers.types import ChatRequest, ProviderError


class OpenAIAdapter:
    protocol = "openai"

    def __init__(self, client: httpx.AsyncClient) -> None:
        self._client = client

    def _url(self, request: ChatRequest) -> str:
        return f"{request.base_url.rstrip('/')}/chat/completions"

    async def stream(self, request: ChatRequest) -> AsyncIterator[str]:
        url = self._url(request)
        async with self._client.stream(
            "POST",
            url,
            headers=build_headers(request),
            json={"model": request.model, "messages": request.messages, "stream": True},
        ) as response:
            if response.status_code != 200:
                body = (await response.aread()).decode(errors="replace")[:500]
                raise ProviderError(
                    f"Provider returned status {response.status_code}: {body}",
                    provider=request.provider,
                    status_code=response.status_code,
                )
            async for line in response.aiter_lines():
                if not line.startswith("data: "):
                    continue
                payload = line[6:].strip()
                if payload == "[DONE]":
                    break
                try:
                    chunk = json.loads(payload)
                except json.JSONDecodeError:
                    continue
                choices = chunk.get("choices") or []
                if not choices:
                    continue
                content = (choices[0].get("delta") or {}).get("content") or ""
                if content:
                    yield content

    async def complete(self, request: ChatRequest) -> dict[str, Any]:
        response = await self._client.post(
            self._url(request),
            headers=build_headers(request),
            json={"model": request.model, "messages": request.messages},
        )
        if response.status_code != 200:
            raise ProviderError(
                f"Provider returned status {response.status_code}: "
                f"{response.text[:500]}",
                provider=request.provider,
                status_code=response.status_code,
            )
        try:
            return response.json()
        except ValueError as exc:
            raise ProviderError(
                "Provider returned invalid JSON",
                provider=request.provider,
            ) from exc

    def extract_text(self, response: dict[str, Any]) -> str:
        try:
            return response["choices"][0]["message"].get("content") or ""
        except (KeyError, IndexError, TypeError):
            return ""
