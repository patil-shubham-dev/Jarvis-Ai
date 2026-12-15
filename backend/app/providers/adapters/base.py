"""The adapter seam: one implementation per wire protocol."""

from __future__ import annotations

from collections.abc import AsyncIterator
from typing import Any, Protocol

from app.providers.types import ChatRequest

ANTHROPIC_VERSION = "2023-06-01"

# Protocol-specific headers needed outside chat calls (e.g. model listing).
PROTOCOL_MODEL_HEADERS = {
    "anthropic": {"anthropic-version": ANTHROPIC_VERSION},
}


def build_headers(request: ChatRequest) -> dict[str, str]:
    headers = {
        request.auth_header: f"{request.auth_prefix}{request.api_key}",
        "Content-Type": "application/json",
    }
    headers.update(request.extra_headers)
    return headers


class ChatAdapter(Protocol):
    protocol: str

    def stream(self, request: ChatRequest) -> AsyncIterator[str]:
        ...

    async def complete(self, request: ChatRequest) -> dict[str, Any]:
        ...

    def extract_text(self, response: dict[str, Any]) -> str:
        ...
