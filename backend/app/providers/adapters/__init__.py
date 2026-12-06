"""Wire-protocol adapters used behind the provider gateway."""

from app.providers.adapters.anthropic import AnthropicAdapter
from app.providers.adapters.google import GoogleAdapter
from app.providers.adapters.openai import OpenAIAdapter

__all__ = ["AnthropicAdapter", "GoogleAdapter", "OpenAIAdapter"]
