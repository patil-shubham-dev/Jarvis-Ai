"""Private provider catalog.

This module is deliberately not exported from the package. Every consumer
goes through ProviderGateway operations or ProviderDescriptor values, which
keeps provider quirks in one place.
"""

from __future__ import annotations

import re
from dataclasses import dataclass

from app.providers.types import ProtocolName, ProviderDescriptor

# Order matters: more specific prefixes are checked before the broad sk- rule.
_PATTERN_SPECS: dict[str, str] = {
    "openrouter": r"^sk-or-v1-|^sk-or-",
    "anthropic": r"^sk-ant-",
    "deepseek": r"^sk-deepseek-",
    "openai": r"^sk-proj-|^sk-",
    "google": r"^AIza",
    "groq": r"^gsk_",
    "mistral": r"^[A-Za-z0-9]{32,}$",
    "nvidia": r"^nvapi-",
}
_PATTERN_ORDER: tuple[str, ...] = tuple(_PATTERN_SPECS)
_COMPILED = {pid: re.compile(pattern) for pid, pattern in _PATTERN_SPECS.items()}

# Environment-key resolution priority. OpenAI, Anthropic, and Google keep the
# precedence the old config had; the remaining entries only ever mattered for
# their own explicit provider id.
ENV_KEY_ORDER: tuple[str, ...] = (
    "openai",
    "anthropic",
    "google",
    "groq",
    "mistral",
    "openrouter",
    "deepseek",
    "nvidia",
)

_FALLBACK_MODELS: dict[str, tuple[dict[str, str], ...]] = {
    "openai": (
        {"id": "gpt-4o", "name": "GPT-4o", "provider": "openai"},
        {"id": "gpt-4o-mini", "name": "GPT-4o Mini", "provider": "openai"},
        {"id": "gpt-4-turbo", "name": "GPT-4 Turbo", "provider": "openai"},
        {"id": "gpt-3.5-turbo", "name": "GPT-3.5 Turbo", "provider": "openai"},
        {"id": "o1-mini", "name": "O1 Mini", "provider": "openai"},
    ),
    "anthropic": (
        {
            "id": "claude-sonnet-4-20250514",
            "name": "Claude Sonnet 4",
            "provider": "anthropic",
        },
    ),
    "google": (
        {"id": "gemini-2.0-flash", "name": "Gemini 2.0 Flash", "provider": "google"},
        {"id": "gemini-2.5-pro", "name": "Gemini 2.5 Pro", "provider": "google"},
    ),
    "groq": (
        {
            "id": "llama-3.3-70b-versatile",
            "name": "Llama 3.3 70B",
            "provider": "groq",
        },
        {"id": "mixtral-8x7b-32768", "name": "Mixtral 8x7B", "provider": "groq"},
    ),
    "mistral": (
        {"id": "mistral-small-latest", "name": "Mistral Small", "provider": "mistral"},
        {
            "id": "mistral-medium-latest",
            "name": "Mistral Medium",
            "provider": "mistral",
        },
    ),
    "openrouter": (
        {
            "id": "openai/gpt-4o",
            "name": "OpenAI GPT-4o (via OR)",
            "provider": "openrouter",
        },
        {
            "id": "anthropic/claude-sonnet-4",
            "name": "Claude Sonnet 4 (via OR)",
            "provider": "openrouter",
        },
    ),
    "deepseek": (
        {"id": "deepseek-chat", "name": "DeepSeek Chat", "provider": "deepseek"},
        {
            "id": "deepseek-reasoner",
            "name": "DeepSeek Reasoner",
            "provider": "deepseek",
        },
    ),
    "nvidia": (
        {
            "id": "meta/llama-3.1-70b-instruct",
            "name": "Llama 3.1 70B Instruct",
            "provider": "nvidia",
        },
        {
            "id": "meta/llama-3.1-8b-instruct",
            "name": "Llama 3.1 8B Instruct",
            "provider": "nvidia",
        },
        {
            "id": "mistralai/mixtral-8x22b-instruct-v0.1",
            "name": "Mixtral 8x22B Instruct",
            "provider": "nvidia",
        },
    ),
}


@dataclass(frozen=True)
class CatalogEntry:
    descriptor: ProviderDescriptor
    api_key_env: str
    models_endpoint: str
    fallback_models: tuple[dict[str, str], ...]


def _entry(
    provider_id: str,
    name: str,
    protocol: ProtocolName,
    base_url: str,
    auth_header: str,
    auth_prefix: str,
    default_model: str,
    api_key_env: str,
) -> CatalogEntry:
    return CatalogEntry(
        descriptor=ProviderDescriptor(
            id=provider_id,
            name=name,
            protocol=protocol,
            base_url=base_url,
            auth_header=auth_header,
            auth_prefix=auth_prefix,
            key_pattern=_PATTERN_SPECS[provider_id],
            default_model=default_model,
        ),
        api_key_env=api_key_env,
        models_endpoint="/models",
        fallback_models=_FALLBACK_MODELS[provider_id],
    )


CATALOG: dict[str, CatalogEntry] = {
    "openai": _entry(
        "openai",
        "OpenAI",
        "openai",
        "https://api.openai.com/v1",
        "Authorization",
        "Bearer ",
        "gpt-4o-mini",
        "OPENAI_API_KEY",
    ),
    "anthropic": _entry(
        "anthropic",
        "Anthropic",
        "anthropic",
        "https://api.anthropic.com/v1",
        "x-api-key",
        "",
        "claude-sonnet-4-20250514",
        "ANTHROPIC_API_KEY",
    ),
    "google": _entry(
        "google",
        "Google Gemini",
        "google",
        "https://generativelanguage.googleapis.com/v1beta",
        "x-goog-api-key",
        "",
        "gemini-2.0-flash",
        "GOOGLE_API_KEY",
    ),
    "groq": _entry(
        "groq",
        "Groq",
        "openai",
        "https://api.groq.com/openai/v1",
        "Authorization",
        "Bearer ",
        "llama-3.3-70b-versatile",
        "GROQ_API_KEY",
    ),
    "mistral": _entry(
        "mistral",
        "Mistral",
        "openai",
        "https://api.mistral.ai/v1",
        "Authorization",
        "Bearer ",
        "mistral-small-latest",
        "MISTRAL_API_KEY",
    ),
    "openrouter": _entry(
        "openrouter",
        "OpenRouter",
        "openai",
        "https://openrouter.ai/api/v1",
        "Authorization",
        "Bearer ",
        "openai/gpt-4o-mini",
        "OPENROUTER_API_KEY",
    ),
    "deepseek": _entry(
        "deepseek",
        "DeepSeek",
        "openai",
        "https://api.deepseek.com/v1",
        "Authorization",
        "Bearer ",
        "deepseek-chat",
        "DEEPSEEK_API_KEY",
    ),
    "nvidia": _entry(
        "nvidia",
        "NVIDIA",
        "openai",
        "https://api.nvcf.nvidia.com/v1",
        "Authorization",
        "Bearer ",
        "meta/llama-3.1-70b-instruct",
        "NVIDIA_API_KEY",
    ),
}


def provider_ids() -> list[str]:
    return list(CATALOG)


def entries() -> list[CatalogEntry]:
    return list(CATALOG.values())


def get_entry(provider_id: str) -> CatalogEntry | None:
    return CATALOG.get(provider_id)


def detect(api_key: str | None) -> str | None:
    if not api_key:
        return None
    for provider_id in _PATTERN_ORDER:
        if _COMPILED[provider_id].match(api_key):
            return provider_id
    if api_key.startswith("sk-"):
        return "openai"
    return None
