"""Provider gateway: one module that knows provider formats and endpoints.

The catalog is an implementation detail. Callers use operations and public
descriptors; nothing outside this package imports the raw provider tables.
"""

from app.providers.gateway import ProviderGateway
from app.providers.types import (
    InvalidProviderSpec,
    ModelList,
    ProviderDescriptor,
    ProviderError,
    ProviderNotDetected,
    ProviderSpec,
    TestResult,
    UnknownProvider,
)

__all__ = [
    "InvalidProviderSpec",
    "ModelList",
    "ProviderDescriptor",
    "ProviderError",
    "ProviderGateway",
    "ProviderNotDetected",
    "ProviderSpec",
    "TestResult",
    "UnknownProvider",
]
