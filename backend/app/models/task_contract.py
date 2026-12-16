"""Structured task metadata shared by planning, policy, and execution."""

from enum import Enum
from typing import Any, Dict, Optional

from pydantic import BaseModel, Field


class RiskClass(str, Enum):
    SAFE = "safe"
    SENSITIVE = "sensitive"
    CONSEQUENT = "consequent"
    BLOCKED = "blocked"


class ApprovalState(str, Enum):
    NOT_REQUIRED = "not_required"
    PENDING = "pending"
    APPROVED = "approved"
    EDITED = "edited"
    CANCELLED = "cancelled"


class VerificationState(str, Enum):
    NOT_STARTED = "not_started"
    PASSED = "passed"
    FAILED = "failed"
    UNAVAILABLE = "unavailable"


class ActionContract(BaseModel):
    """The minimum information required before a tool may execute."""

    tool_name: str
    arguments: Dict[str, Any] = Field(default_factory=dict)
    risk_class: RiskClass = RiskClass.SAFE
    requires_approval: bool = False
    approval_state: ApprovalState = ApprovalState.NOT_REQUIRED
    reversible: bool = True
    expected_result: str = ""
    verification_method: str = ""
    sensitivity: str = "normal"


class ActionResult(BaseModel):
    """A truthful execution result; success requires verification when defined."""

    success: bool
    output: Optional[Any] = None
    error: Optional[str] = None
    evidence: Dict[str, Any] = Field(default_factory=dict)
    verification: VerificationState = VerificationState.NOT_STARTED
    simulated: bool = False
