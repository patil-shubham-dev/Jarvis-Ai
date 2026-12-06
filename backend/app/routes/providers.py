"""Provider discovery endpoints."""

from typing import Annotated

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from app.deps import get_gateway
from app.providers import ProviderError, ProviderGateway
from app.providers.types import PROTOCOLS

router = APIRouter()

GatewayDep = Annotated[ProviderGateway, Depends(get_gateway)]


class DetectProviderRequest(BaseModel):
    api_key: str = Field(..., min_length=1, max_length=256)


class ListModelsRequest(BaseModel):
    api_key: str = Field(..., min_length=1, max_length=256)
    provider: str | None = Field(default=None, max_length=64)


@router.get("/api/providers")
async def list_providers(gateway: GatewayDep) -> dict:
    return {
        "providers": [descriptor.to_public_dict() for descriptor in gateway.descriptors()],
        "custom": {"enabled": True, "protocols": list(PROTOCOLS)},
    }


@router.post("/api/providers/detect")
async def detect_provider_endpoint(
    req: DetectProviderRequest,
    gateway: GatewayDep,
) -> dict:
    provider_id = gateway.identify(req.api_key)
    if not provider_id:
        return {
            "provider": None,
            "error": "Could not detect provider from API key",
        }
    descriptor = gateway.descriptor(provider_id)
    return {"provider": provider_id, "name": descriptor.name}


@router.post("/api/providers/models")
async def list_models_endpoint(
    req: ListModelsRequest,
    gateway: GatewayDep,
) -> dict:
    provider_id = req.provider or gateway.identify(req.api_key)
    if not provider_id:
        return {"models": [], "error": "Could not detect provider"}
    try:
        result = await gateway.list_models(req.api_key, provider_id)
    except ProviderError as exc:
        return {"models": [], "error": str(exc)}
    return {
        "provider": provider_id,
        "models": result.models,
        "source": result.source,
    }
