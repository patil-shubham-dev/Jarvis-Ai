"""Shared FastAPI dependencies."""

from app.providers import ProviderGateway

gateway = ProviderGateway()


def get_gateway() -> ProviderGateway:
    """Injection seam for routes and tests."""
    return gateway


async def close_gateway() -> None:
    await gateway.aclose()
