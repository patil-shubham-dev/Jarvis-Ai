"""OpenAI-shaped proxy endpoints with optional custom provider access."""

import json
from typing import Annotated, Any, Literal

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field, field_validator, model_validator

from app.config import config
from app.deps import get_gateway
from app.providers import (
    InvalidProviderSpec,
    ProviderError,
    ProviderGateway,
    ProviderSpec,
)
from app.providers.types import validate_spec

router = APIRouter()

GatewayDep = Annotated[ProviderGateway, Depends(get_gateway)]

MAX_REQUEST_BODY = 1_048_576


class CustomProviderFields(BaseModel):
    """Access details for an API that is not in the provider catalog."""

    protocol: Literal["openai", "anthropic", "google"] | None = None
    base_url: str | None = Field(default=None, max_length=2048)
    auth_header: str | None = Field(default=None, max_length=64)
    auth_prefix: str | None = Field(default=None, max_length=64)
    extra_headers: dict[str, str] = Field(default_factory=dict)

    @model_validator(mode="after")
    def validate_custom_provider(self):
        has_details = bool(
            self.protocol
            or self.auth_header
            or self.auth_prefix
            or self.extra_headers
        )
        if self.base_url is None:
            if has_details:
                raise ValueError(
                    "base_url is required when custom provider fields are supplied"
                )
            return self

        try:
            validate_spec(
                self.to_spec(),
                require_base_url=True,
                require_model=False,
            )
        except InvalidProviderSpec as exc:
            raise ValueError(str(exc)) from exc
        if not config.is_allowed_proxy_url(self.base_url):
            raise ValueError(f"Proxy domain not allowed: {self.base_url}")
        return self

    def to_spec(self, model: str | None = None) -> ProviderSpec | None:
        if self.base_url is None:
            return None
        return ProviderSpec(
            protocol=self.protocol or "openai",
            base_url=self.base_url,
            auth_header=self.auth_header,
            auth_prefix=self.auth_prefix,
            model=model,
            extra_headers=self.extra_headers,
        )


class ChatProxyRequest(CustomProviderFields):
    api_key: str | None = Field(default=None, max_length=1024)
    messages: list[dict[str, Any]] = Field(default_factory=list)
    model: str | None = Field(default=None, max_length=200)

    @field_validator("messages")
    @classmethod
    def validate_messages(cls, value):
        if len(json.dumps(value)) > MAX_REQUEST_BODY:
            raise ValueError("Messages payload too large")
        if len(value) > 200:
            raise ValueError("Too many messages")
        return value


class ConnectionTestRequest(CustomProviderFields):
    api_key: str | None = Field(default=None, max_length=1024)
    model: str | None = Field(default=None, max_length=200)


class EmbeddingProxyRequest(CustomProviderFields):
    api_key: str | None = Field(default=None, max_length=1024)
    model: str | None = Field(default=None, max_length=200)
    input: str = Field(default="", max_length=32768)


@router.post("/api/proxy/test")
async def proxy_test_connection(
    request: ConnectionTestRequest,
    gateway: GatewayDep,
) -> dict:
    api_key = request.api_key or gateway.env_api_key()
    if not api_key:
        return {"success": False, "error": "No API key provided"}
    if request.base_url and not request.model:
        return {
            "success": False,
            "error": "model is required for a custom provider",
        }

    result = await gateway.test_connection(
        api_key, request.to_spec(model=request.model)
    )
    if not result.success:
        return {"success": False, "error": result.error or "Connection failed"}
    return {
        "success": True,
        "provider": result.provider,
        "model": result.model,
        "response": result.content,
    }


@router.post("/api/proxy/chat")
async def proxy_chat_completion(
    request: ChatProxyRequest,
    gateway: GatewayDep,
) -> dict:
    api_key = request.api_key or gateway.env_api_key()
    if not api_key:
        return {"error": "No API key provided"}
    if request.base_url and not request.model:
        return {"error": "model is required for a custom provider"}

    try:
        return await gateway.complete_chat(
            api_key,
            request.model or "",
            request.messages,
            request.to_spec(),
        )
    except ProviderError as exc:
        return {"error": f"Proxy request failed: {exc}"}


@router.post("/api/proxy/embeddings")
async def proxy_embeddings(
    request: EmbeddingProxyRequest,
    gateway: GatewayDep,
) -> dict:
    api_key = request.api_key or gateway.env_api_key()
    if not api_key:
        return {"error": "No API key provided."}

    try:
        return await gateway.embed(
            api_key,
            request.model or config.models.embedding,
            request.input,
            request.to_spec(),
        )
    except ProviderError as exc:
        return {"error": f"Proxy request failed: {exc}"}
