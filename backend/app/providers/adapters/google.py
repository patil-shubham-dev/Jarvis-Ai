"""Google Gemini generateContent API."""

from __future__ import annotations

import json
from collections.abc import AsyncIterator
from typing import Any
from urllib.parse import quote

import httpx

from app.providers.adapters.base import build_headers
from app.providers.types import ChatRequest, ProviderError


class GoogleAdapter:
    protocol = "google"

    def __init__(self, client: httpx.AsyncClient) -> None:
        self._client = client

    def _url(self, request: ChatRequest, method: str) -> str:
        base = request.base_url.rstrip("/")
        model = quote(request.model, safe="")
        return f"{base}/models/{model}:{method}"

    def _contents(self, request: ChatRequest) -> tuple[list[dict[str, Any]], str]:
        contents: list[dict[str, Any]] = []
        system_parts: list[str] = []
        for message in request.messages:
            role = message.get("role")
            text = str(message.get("content", ""))
            if role == "system":
                system_parts.append(text)
                continue
            if role == "assistant":
                role = "model"
            if role not in ("user", "model"):
                continue
            contents.append({"role": role, "parts": [{"text": text}]})
        return contents, "\n\n".join(system_parts)

    def _body(self, request: ChatRequest) -> dict[str, Any]:
        contents, system = self._contents(request)
        body: dict[str, Any] = {"contents": contents}
        if system:
            body["systemInstruction"] = {"parts": [{"text": system}]}
        return body

    async def stream(self, request: ChatRequest) -> AsyncIterator[str]:
        async with self._client.stream(
            "POST",
            self._url(request, "streamGenerateContent"),
            headers=build_headers(request),
            params={"alt": "sse"},
            json=self._body(request),
        ) as response:
            if response.status_code != 200:
                body = (await response.aread()).decode(errors="replace")[:500]
                raise ProviderError(
                    f"Google returned status {response.status_code}: {body}",
                    provider=request.provider,
                    status_code=response.status_code,
                )
            async for line in response.aiter_lines():
                if not line:
                    continue
                payload = line[6:].strip() if line.startswith("data:") else line.strip()
                if payload == "[DONE]":
                    break
                try:
                    chunk = json.loads(payload)
                except json.JSONDecodeError:
                    continue
                candidates = chunk.get("candidates") or []
                if not candidates:
                    continue
                parts = (candidates[0].get("content") or {}).get("parts") or []
                for part in parts:
                    text = part.get("text", "")
                    if text:
                        yield text

    async def complete(self, request: ChatRequest) -> dict[str, Any]:
        response = await self._client.post(
            self._url(request, "generateContent"),
            headers=build_headers(request),
            json=self._body(request),
        )
        if response.status_code != 200:
            raise ProviderError(
                f"Google returned status {response.status_code}: "
                f"{response.text[:500]}",
                provider=request.provider,
                status_code=response.status_code,
            )
        try:
            return response.json()
        except ValueError as exc:
            raise ProviderError(
                "Google returned invalid JSON",
                provider=request.provider,
            ) from exc

    def extract_text(self, response: dict[str, Any]) -> str:
        candidates = response.get("candidates") or []
        if not candidates:
            return ""
        parts = (candidates[0].get("content") or {}).get("parts") or []
        return "".join(part.get("text", "") for part in parts if isinstance(part, dict))
