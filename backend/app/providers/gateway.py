"""Resolve provider calls and dispatch them to protocol adapters."""

from __future__ import annotations

import os
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.config import config
from app.providers import catalog
from app.providers import models as model_parser
from app.providers.adapters.anthropic import AnthropicAdapter
from app.providers.adapters.base import PROTOCOL_MODEL_HEADERS, ChatAdapter
from app.providers.adapters.google import GoogleAdapter
from app.providers.adapters.openai import OpenAIAdapter
from app.providers.types import (
    MAX_MODEL,
    ChatRequest,
    InvalidProviderSpec,
    ModelList,
    ProviderDescriptor,
    ProviderError,
    ProviderNotDetected,
    ProviderSpec,
    TestResult,
    UnknownProvider,
    default_auth_for,
    validate_extra_headers,
    validate_spec,
)

_ADAPTER_TYPES = {
    "openai": OpenAIAdapter,
    "anthropic": AnthropicAdapter,
    "google": GoogleAdapter,
}


class ProviderGateway:
    """The one module that turns provider intent into a wire request.

    The HTTP client is injected (or created lazily) so tests can drive the
    real adapters through httpx.MockTransport instead of mocking the seam.
    """

    def __init__(
        self,
        client: httpx.AsyncClient | None = None,
        *,
        timeout: float = 120.0,
    ) -> None:
        self._client = client
        self._owns_client = client is None
        self._timeout = timeout
        self._adapters: dict[str, ChatAdapter] = {}

    # ── lifecycle ──────────────────────────────────────────────────

    def _http(self) -> httpx.AsyncClient:
        if self._client is None:
            self._client = httpx.AsyncClient(
                timeout=self._timeout,
                limits=httpx.Limits(
                    max_keepalive_connections=20, max_connections=100
                ),
            )
        return self._client

    async def aclose(self) -> None:
        if self._owns_client and self._client is not None:
            await self._client.aclose()
            self._client = None
            self._adapters.clear()

    def _adapter(self, protocol: str) -> ChatAdapter:
        adapter = self._adapters.get(protocol)
        if adapter is None:
            adapter = _ADAPTER_TYPES[protocol](self._http())
            self._adapters[protocol] = adapter
        return adapter

    # ── catalog operations ─────────────────────────────────────────

    def identify(self, api_key: str | None) -> str | None:
        return catalog.detect(api_key)

    def provider_ids(self) -> list[str]:
        return catalog.provider_ids()

    def descriptors(self) -> list[ProviderDescriptor]:
        return [entry.descriptor for entry in catalog.entries()]

    def descriptor(self, provider_id: str) -> ProviderDescriptor:
        entry = catalog.get_entry(provider_id)
        if entry is None:
            raise UnknownProvider(f"Unknown provider: {provider_id}")
        return entry.descriptor

    def env_api_key(self) -> str:
        for provider_id in catalog.ENV_KEY_ORDER:
            entry = catalog.get_entry(provider_id)
            if entry is None or not entry.api_key_env:
                continue
            value = os.getenv(entry.api_key_env, "")
            if value:
                return value
        return ""

    # ── model listing ──────────────────────────────────────────────

    async def list_models(
        self, api_key: str, provider_id: str | None = None
    ) -> ModelList:
        resolved_id = provider_id or self.identify(api_key)
        if not resolved_id:
            raise ProviderNotDetected("Could not detect provider from API key")
        entry = catalog.get_entry(resolved_id)
        if entry is None:
            raise UnknownProvider(f"Unknown provider: {resolved_id}")

        descriptor = entry.descriptor
        headers = {
            descriptor.auth_header: f"{descriptor.auth_prefix}{api_key}",
        }
        headers.update(PROTOCOL_MODEL_HEADERS.get(descriptor.protocol, {}))
        url = f"{descriptor.base_url.rstrip('/')}{entry.models_endpoint}"
        try:
            response = await self._http().get(url, headers=headers, timeout=15.0)
            if response.status_code != 200:
                return ModelList(model_parser.fallback_models(resolved_id), "fallback")
            return ModelList(
                model_parser.parse_models(resolved_id, response.json()), "remote"
            )
        except (httpx.HTTPError, ValueError, KeyError, TypeError, AttributeError):
            return ModelList(model_parser.fallback_models(resolved_id), "fallback")

    # ── chat operations ────────────────────────────────────────────

    def _resolve(
        self,
        api_key: str,
        model: str | None,
        messages: list[dict[str, Any]],
        spec: ProviderSpec | None,
    ) -> ChatRequest:
        if not api_key:
            raise ProviderNotDetected("No API key provided")
        if any(ch in api_key for ch in "\r\n"):
            raise ProviderNotDetected("Invalid API key")

        if spec is not None:
            validate_spec(spec, require_base_url=True, require_model=False)
            base_url = (spec.base_url or "").strip().rstrip("/")
            if not config.is_allowed_proxy_url(base_url):
                raise InvalidProviderSpec("Proxy domain not allowed")
            resolved_model = (spec.model or model or "").strip()
            if not resolved_model:
                raise InvalidProviderSpec(
                    "model is required for a custom provider"
                )
            if len(resolved_model) > MAX_MODEL:
                raise InvalidProviderSpec("model name is too long")
            if any(ord(ch) < 32 or ord(ch) == 127 for ch in resolved_model):
                raise InvalidProviderSpec("model contains control characters")
            default_header, default_prefix = default_auth_for(spec.protocol)
            return ChatRequest(
                api_key=api_key,
                model=resolved_model,
                messages=list(messages),
                base_url=base_url,
                auth_header=spec.auth_header or default_header,
                auth_prefix=(
                    spec.auth_prefix
                    if spec.auth_prefix is not None
                    else default_prefix
                ),
                extra_headers=validate_extra_headers(spec.extra_headers or {}),
                provider="custom",
                protocol=spec.protocol,
            )

        provider_id = self.identify(api_key)
        if not provider_id:
            raise ProviderNotDetected(
                "Could not detect provider from API key format"
            )
        descriptor = self.descriptor(provider_id)
        resolved_model = (model or descriptor.default_model).strip()
        if any(ord(ch) < 32 or ord(ch) == 127 for ch in resolved_model):
            raise ProviderError(
                "Model name contains control characters", provider=provider_id
            )
        return ChatRequest(
            api_key=api_key,
            model=resolved_model,
            messages=list(messages),
            base_url=descriptor.base_url.rstrip("/"),
            auth_header=descriptor.auth_header,
            auth_prefix=descriptor.auth_prefix,
            provider=provider_id,
            protocol=descriptor.protocol,
        )

    def stream_chat(
        self,
        api_key: str,
        model: str | None,
        messages: list[dict[str, Any]],
        spec: ProviderSpec | None = None,
    ) -> AsyncIterator[str]:
        request = self._resolve(api_key, model, messages, spec)
        adapter = self._adapter(request.protocol)
        return self._wrap_stream(adapter, request)

    async def _wrap_stream(
        self, adapter: ChatAdapter, request: ChatRequest
    ) -> AsyncIterator[str]:
        try:
            async for token in adapter.stream(request):
                yield token
        except httpx.HTTPError as exc:
            raise ProviderError(
                f"Provider request failed: {exc}",
                provider=request.provider,
            ) from exc

    async def complete_chat(
        self,
        api_key: str,
        model: str | None,
        messages: list[dict[str, Any]],
        spec: ProviderSpec | None = None,
    ) -> dict[str, Any]:
        request = self._resolve(api_key, model, messages, spec)
        try:
            return await self._adapter(request.protocol).complete(request)
        except httpx.HTTPError as exc:
            raise ProviderError(
                f"Provider request failed: {exc}",
                provider=request.provider,
            ) from exc

    async def test_connection(
        self,
        api_key: str,
        spec: ProviderSpec | None = None,
    ) -> TestResult:
        try:
            request = self._resolve(
                api_key,
                spec.model if spec else None,
                [{"role": "user", "content": "Reply with one word: OK"}],
                spec,
            )
        except ProviderError as exc:
            return TestResult(success=False, error=str(exc))

        adapter = self._adapter(request.protocol)
        try:
            response = await adapter.complete(request)
        except ProviderError as exc:
            return TestResult(
                success=False,
                provider=request.provider,
                model=request.model,
                error=str(exc),
            )
        except httpx.HTTPError as exc:
            return TestResult(
                success=False,
                provider=request.provider,
                model=request.model,
                error=f"Connection failed: {exc}",
            )
        content = adapter.extract_text(response) or "OK"
        return TestResult(
            success=True,
            provider=request.provider,
            model=request.model,
            content=content,
        )

    # ── embeddings ─────────────────────────────────────────────────

    async def embed(
        self,
        api_key: str,
        model: str,
        text: str,
        spec: ProviderSpec | None = None,
    ) -> dict[str, Any]:
        if not api_key:
            raise ProviderNotDetected("No API key provided")
        if any(ch in api_key for ch in "\r\n"):
            raise ProviderNotDetected("Invalid API key")
        model = (model or "").strip()
        if any(ord(ch) < 32 or ord(ch) == 127 for ch in model):
            raise ProviderError("Model name contains control characters")

        if spec is not None:
            validate_spec(spec, require_base_url=True, require_model=False)
            if spec.protocol != "openai":
                raise InvalidProviderSpec(
                    "Embeddings require the openai protocol"
                )
            base_url = (spec.base_url or "").strip().rstrip("/")
            if not config.is_allowed_proxy_url(base_url):
                raise InvalidProviderSpec("Proxy domain not allowed")
            default_header, default_prefix = default_auth_for("openai")
            header = spec.auth_header or default_header
            prefix = (
                spec.auth_prefix
                if spec.auth_prefix is not None
                else default_prefix
            )
            headers = {
                header: f"{prefix}{api_key}",
                "Content-Type": "application/json",
            }
            headers.update(validate_extra_headers(spec.extra_headers or {}))
        else:
            descriptor = self.descriptor("openai")
            base_url = descriptor.base_url.rstrip("/")
            headers = {
                descriptor.auth_header: f"{descriptor.auth_prefix}{api_key}",
                "Content-Type": "application/json",
            }

        try:
            response = await self._http().post(
                f"{base_url}/embeddings",
                headers=headers,
                json={"model": model, "input": text},
            )
        except httpx.HTTPError as exc:
            raise ProviderError(
                f"Provider request failed: {exc}",
                provider="custom" if spec else "openai",
            ) from exc
        if response.status_code != 200:
            raise ProviderError(
                f"Provider returned status {response.status_code}: "
                f"{response.text[:500]}",
                provider="custom" if spec else "openai",
                status_code=response.status_code,
            )
        try:
            return response.json()
        except ValueError as exc:
            raise ProviderError("Provider returned invalid JSON") from exc
