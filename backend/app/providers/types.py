"""Value types shared by the gateway, its adapters, and its callers."""

from __future__ import annotations

import re
from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import Any, Literal

ProtocolName = Literal["openai", "anthropic", "google"]
PROTOCOLS: tuple[str, ...] = ("openai", "anthropic", "google")

# Presentation defaults for caller-supplied providers. Catalog entries carry
# their own auth shape in ProviderDescriptor.
DEFAULT_AUTH: dict[str, tuple[str, str]] = {
    "openai": ("Authorization", "Bearer "),
    "anthropic": ("x-api-key", ""),
    "google": ("x-goog-api-key", ""),
}

RESERVED_HEADERS = frozenset(
    {"host", "content-length", "transfer-encoding", "connection"}
)
HEADER_NAME = re.compile(r"^[A-Za-z0-9!#$%&'*+\-.^_`|~]+$")
MAX_EXTRA_HEADERS = 20
MAX_EXTRA_HEADER_BYTES = 4096
MAX_HEADER_VALUE = 1024
MAX_BASE_URL = 2048
MAX_MODEL = 200


class ProviderError(Exception):
    """A provider call failed in a way the caller can report."""

    def __init__(
        self,
        message: str,
        *,
        provider: str | None = None,
        status_code: int | None = None,
    ) -> None:
        super().__init__(message)
        self.provider = provider
        self.status_code = status_code


class ProviderNotDetected(ProviderError):
    """The API key does not match any catalog entry."""


class UnknownProvider(ProviderError):
    """A caller named a provider id that is not in the catalog."""


class InvalidProviderSpec(ProviderError, ValueError):
    """A custom provider spec is unsafe or incomplete."""


@dataclass(frozen=True)
class ProviderDescriptor:
    """Portable provider knowledge, safe to expose to clients.

    Contains no environment variable names and no secrets. It is enough for
    a client to detect a key locally and render the provider without keeping
    its own catalog.
    """

    id: str
    name: str
    protocol: ProtocolName
    base_url: str
    auth_header: str
    auth_prefix: str
    key_pattern: str
    default_model: str

    def to_public_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "protocol": self.protocol,
            "base_url": self.base_url,
            "auth": {"header": self.auth_header, "prefix": self.auth_prefix},
            "key_pattern": self.key_pattern,
            "default_model": self.default_model,
        }


@dataclass(frozen=True)
class ProviderSpec:
    """Caller-supplied access details for an API outside the catalog."""

    protocol: str = "openai"
    base_url: str | None = None
    auth_header: str | None = None
    auth_prefix: str | None = None
    model: str | None = None
    extra_headers: Mapping[str, str] = field(default_factory=dict)


@dataclass(frozen=True)
class ChatRequest:
    """A fully resolved provider call. Adapters never read the catalog."""

    api_key: str
    model: str
    messages: list[dict[str, Any]]
    base_url: str
    auth_header: str
    auth_prefix: str
    protocol: str = "openai"
    extra_headers: Mapping[str, str] = field(default_factory=dict)
    provider: str | None = None


@dataclass(frozen=True)
class ModelList:
    models: list[dict[str, Any]]
    source: Literal["remote", "fallback"]


@dataclass(frozen=True)
class TestResult:
    success: bool
    provider: str | None = None
    model: str | None = None
    content: str = ""
    error: str | None = None


def default_auth_for(protocol: str) -> tuple[str, str]:
    return DEFAULT_AUTH.get(protocol, DEFAULT_AUTH["openai"])


def validate_extra_headers(headers: Mapping[str, str]) -> dict[str, str]:
    """Reject headers that can change routing or framing."""
    if not headers:
        return {}
    try:
        items = list(headers.items())
    except AttributeError as exc:
        raise InvalidProviderSpec("extra_headers must be an object") from exc
    if len(items) > MAX_EXTRA_HEADERS:
        raise InvalidProviderSpec(
            f"extra_headers supports at most {MAX_EXTRA_HEADERS} entries"
        )

    cleaned: dict[str, str] = {}
    seen_names = set()
    total = 0
    for raw_name, raw_value in items:
        if not isinstance(raw_name, str) or not isinstance(raw_value, str):
            raise InvalidProviderSpec("header names and values must be strings")
        name = raw_name.strip()
        if not name or not HEADER_NAME.match(name):
            raise InvalidProviderSpec(f"Invalid header name: {raw_name!r}")
        lowered = name.lower()
        if lowered in RESERVED_HEADERS:
            raise InvalidProviderSpec(f"Header {name!r} cannot be overridden")
        if lowered in seen_names:
            raise InvalidProviderSpec(f"Duplicate header: {name!r}")
        seen_names.add(lowered)
        if "\r" in raw_value or "\n" in raw_value:
            raise InvalidProviderSpec(f"Header {name!r} contains a newline")
        if len(raw_value) > MAX_HEADER_VALUE:
            raise InvalidProviderSpec(f"Header {name!r} is too long")
        total += len(name) + len(raw_value)
        cleaned[name] = raw_value
    if total > MAX_EXTRA_HEADER_BYTES:
        raise InvalidProviderSpec("extra_headers payload is too large")
    return cleaned


def validate_spec(
    spec: ProviderSpec,
    *,
    require_base_url: bool = True,
    require_model: bool = False,
) -> None:
    """Validate the structural shape of a custom provider spec.

    The proxy-domain policy is enforced separately because it belongs to the
    application config, not to provider knowledge.
    """
    if spec.protocol not in PROTOCOLS:
        raise InvalidProviderSpec(f"Unsupported protocol: {spec.protocol!r}")

    if spec.base_url is not None and not isinstance(spec.base_url, str):
        raise InvalidProviderSpec("base_url must be a string")
    base_url = (spec.base_url or "").strip()
    if require_base_url and not base_url:
        raise InvalidProviderSpec("base_url is required for a custom provider")
    if base_url and len(base_url) > MAX_BASE_URL:
        raise InvalidProviderSpec("base_url is too long")

    if spec.auth_header is not None:
        if not isinstance(spec.auth_header, str):
            raise InvalidProviderSpec("auth_header must be a string")
        header = spec.auth_header.strip()
        if not header or not HEADER_NAME.match(header):
            raise InvalidProviderSpec("auth_header is not a valid header name")
        if header.lower() in RESERVED_HEADERS:
            raise InvalidProviderSpec(f"auth_header cannot be {header!r}")

    if spec.auth_prefix is not None:
        if not isinstance(spec.auth_prefix, str):
            raise InvalidProviderSpec("auth_prefix must be a string")
        if "\r" in spec.auth_prefix or "\n" in spec.auth_prefix:
            raise InvalidProviderSpec("auth_prefix contains a newline")
        if len(spec.auth_prefix) > 64:
            raise InvalidProviderSpec("auth_prefix is too long")

    if spec.model is not None and not isinstance(spec.model, str):
        raise InvalidProviderSpec("model must be a string")
    model = (spec.model or "").strip()
    if require_model and not model:
        raise InvalidProviderSpec("model is required for a custom provider")
    if model and len(model) > MAX_MODEL:
        raise InvalidProviderSpec("model name is too long")

    validate_extra_headers(spec.extra_headers or {})
