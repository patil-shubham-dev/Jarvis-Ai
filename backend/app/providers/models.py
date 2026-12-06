"""Model-list parsing and fallback defaults."""

from __future__ import annotations

from typing import Any

from app.providers import catalog

_OPENAI_COMPATIBLE = ("openai", "groq", "mistral", "openrouter", "deepseek", "nvidia")


def parse_models(provider_id: str, data: dict) -> list[dict[str, Any]]:
    if not isinstance(data, dict):
        return []
    if provider_id in _OPENAI_COMPATIBLE:
        raw = data.get("data", [])
        chat_keywords = [
            "gpt",
            "o1",
            "o3",
            "chat",
            "claude",
            "gemini",
            "llama",
            "mixtral",
            "mistral",
            "deepseek",
        ]
        blacklist = [
            "instruct",
            "realtime",
            "audio",
            "embedding",
            "moderation",
            "whisper",
            "tts",
            "dall-e",
        ]
        models = []
        for model in raw:
            model_id = model.get("id", "")
            if not any(keyword in model_id.lower() for keyword in chat_keywords):
                continue
            if any(blocked in model_id.lower() for blocked in blacklist):
                continue
            models.append(
                {
                    "id": model_id,
                    "name": model.get("id", ""),
                    "provider": provider_id,
                }
            )
        return sorted(models, key=lambda item: item["id"])
    if provider_id == "anthropic":
        raw = data.get("data", [])
        return [
            {
                "id": model["id"],
                "name": model.get("display_name", model["id"]),
                "provider": provider_id,
            }
            for model in raw
        ]
    if provider_id == "google":
        raw = data.get("models", [])
        chat_models = []
        for model in raw:
            name = model.get("name", "")
            short_id = name.replace("models/", "", 1) if name.startswith("models/") else name
            methods = model.get("supportedGenerationMethods", [])
            if "generateContent" not in methods:
                continue
            if "embedding" in short_id.lower():
                continue
            chat_models.append(
                {
                    "id": short_id,
                    "name": model.get("displayName", short_id),
                    "provider": provider_id,
                }
            )
        return sorted(chat_models, key=lambda item: item["id"])
    return []


def fallback_models(provider_id: str) -> list[dict[str, Any]]:
    entry = catalog.get_entry(provider_id)
    if entry is None:
        return []
    return [dict(model) for model in entry.fallback_models]
