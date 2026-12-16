from datetime import datetime
from enum import Enum
from typing import Any

from pydantic import BaseModel, Field

from app.models.task_contract import ApprovalState, RiskClass, VerificationState


class AgentState(str, Enum):
    IDLE = "idle"
    THINKING = "thinking"
    PLANNING = "planning"
    EXECUTING = "executing"
    VERIFYING = "verifying"
    WAITING_FOR_TOOL = "waiting_for_tool"
    COMPLETED = "completed"
    FAILED = "failed"

class AgentThought(BaseModel):
    agent_name: str
    state: AgentState
    content: str
    timestamp: datetime = Field(default_factory=datetime.now)
    metadata: dict[str, Any] = {}

class PlanStep(BaseModel):
    id: str
    description: str
    action_type: str
    params: dict[str, Any] = {}
    status: str = "pending"
    risk_class: RiskClass = RiskClass.SAFE
    requires_approval: bool = False
    approval_state: ApprovalState = ApprovalState.NOT_REQUIRED
    reversible: bool = True
    expected_result: str = ""
    verification_method: str = ""
    verification: VerificationState = VerificationState.NOT_STARTED
    simulated: bool = False
    result: Any | None = None
    error: str | None = None
    started_at: datetime | None = None
    completed_at: datetime | None = None

    def model_dump(self, **kwargs):
        data = super().model_dump(**kwargs)
        if self.result is not None:
            try:
                data["result"] = str(self.result)
            except Exception:  # noqa: BLE001 - keep arbitrary result values serializable
                data["result"] = None
        return data

class Plan(BaseModel):
    id: str
    goal: str
    steps: list[PlanStep] = []
    status: str = "created"
    created_at: datetime = Field(default_factory=datetime.now)
    completed_at: datetime | None = None
    error: str | None = None

class AgentContext(BaseModel):
    session_id: str
    conversation_history: list[dict[str, Any]] = []
    memory_context: str = ""
    active_plan: Plan | None = None
    metadata: dict[str, Any] = {}
