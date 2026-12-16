from enum import Enum
from typing import Any

from pydantic import BaseModel


class IntentCategory(str, Enum):
    CASUAL = "casual conversation"
    QUESTION = "question answering"
    MEMORY_RETRIEVAL = "memory retrieval"
    TASK_CREATION = "task creation"
    WORKFLOW_EXECUTION = "workflow execution"
    DEVICE_CONTROL = "device control"
    APP_AUTOMATION = "app automation"
    MEETING_ASSISTANT = "meeting assistant"
    DOCUMENT_ANALYSIS = "document analysis"
    SCREEN_UNDERSTANDING = "screen understanding"
    FOLLOW_UP = "follow-up continuation"
    VOICE_INTERACTION = "voice interaction"

class IntentClassification(BaseModel):
    category: IntentCategory
    confidence: float
    reasoning: str
    extracted_entities: dict[str, Any] = {}
    structured_output: dict[str, Any] | None = None
