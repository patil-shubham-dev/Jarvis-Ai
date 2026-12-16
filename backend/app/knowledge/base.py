"""Provider-neutral knowledge source contracts."""

from abc import ABC, abstractmethod
from enum import Enum
from typing import Any, Dict, List

from pydantic import BaseModel, Field


class KnowledgeSourceStatus(str, Enum):
    DISCONNECTED = "disconnected"
    READY = "ready"
    ERROR = "error"


class KnowledgeItem(BaseModel):
    id: str
    title: str = ""
    text: str
    source: str
    source_url: str = ""
    category: str = "knowledge"
    confidence: float = 1.0
    sensitivity: str = "normal"
    metadata: Dict[str, Any] = Field(default_factory=dict)


class KnowledgeSource(ABC):
    name: str

    @property
    @abstractmethod
    def status(self) -> KnowledgeSourceStatus:
        raise NotImplementedError

    @abstractmethod
    async def search(self, query: str, limit: int = 5) -> List[KnowledgeItem]:
        raise NotImplementedError

    @abstractmethod
    async def get(self, item_id: str) -> KnowledgeItem | None:
        raise NotImplementedError
