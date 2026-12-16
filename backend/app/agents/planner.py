import logging
from typing import Any

from langchain.output_parsers import PydanticOutputParser
from langchain.prompts import ChatPromptTemplate
from langchain_openai import ChatOpenAI
from pydantic import BaseModel

from app.models.task_contract import RiskClass

logger = logging.getLogger(__name__)

class TaskStep(BaseModel):
    id: str
    description: str
    action_type: str # "android_intent", "system_call", "app_launch", "reasoning"
    params: dict[str, Any]
    status: str = "pending"
    risk_class: RiskClass = RiskClass.SAFE
    requires_approval: bool = False
    reversible: bool = True
    expected_result: str = ""
    verification_method: str = ""

class TaskPlan(BaseModel):
    goal: str
    steps: list[TaskStep]
    estimated_time: str

class PlannerAgent:
    def __init__(self, provider: str = "openai", model: str = "gpt-4o-mini"):
        self.provider = provider
        self.model_name = model
        self.parser = PydanticOutputParser(pydantic_object=TaskPlan)
        try:
            self.llm = ChatOpenAI(model=self.model_name, temperature=0)
        except Exception as exc:  # noqa: BLE001 - planner falls back to templates when LLM init fails
            # The orchestrator must start even when no OpenAI key is
            # configured; other providers and the template path still work.
            logger.warning("Planner LLM unavailable, using template plans: %s", exc)
            self.llm = None

    async def create_plan(self, goal: str, context: dict[str, Any] | None = None) -> TaskPlan:
        """Decomposes a complex mobile-centric goal into executable steps."""
        context = context or {}
        lower_goal = goal.lower()
        if "instagram" in lower_goal and any(word in lower_goal for word in ("dm", "message", "enquir", "collab")):
            return TaskPlan(
                goal=goal,
                estimated_time="2-5 minutes",
                steps=[
                    TaskStep(
                        id="instagram-open",
                        description="Open Instagram and verify the active account and inbox",
                        action_type="app_launch",
                        params={"package": "com.instagram.android", "screen": "inbox"},
                        expected_result="The requested Instagram inbox is visible",
                        verification_method="foreground package and inbox controls are present",
                    ),
                    TaskStep(
                        id="instagram-read",
                        description="Read unread Instagram conversations without sending or changing them",
                        action_type="android_workflow",
                        params={"workflow": "instagram_enquiry_triage", "mode": "read_only"},
                        expected_result="Unread conversations are available for classification",
                        verification_method="conversation list and message content are readable",
                    ),
                    TaskStep(
                        id="instagram-classify",
                        description="Classify product enquiries and company collaboration requests",
                        action_type="reasoning",
                        params={"workflow": "instagram_enquiry_triage", "categories": ["product_enquiry", "company_collaboration"]},
                        expected_result="Relevant conversations are summarized with confidence",
                        verification_method="each result has a category and summary",
                    ),
                    TaskStep(
                        id="instagram-report",
                        description="Show the relevant conversations in Jarvis and ask whether to draft replies",
                        action_type="android_workflow",
                        params={"workflow": "instagram_enquiry_triage", "mode": "report_and_ask"},
                        expected_result="The user sees the triage results and a reply choice",
                        verification_method="main Jarvis session receives the report",
                    ),
                ],
            )
        if self.llm is None:
            return TaskPlan(
                goal=goal,
                steps=[
                    TaskStep(
                        id="1",
                        description=f"Reason about and complete the goal: {goal}",
                        action_type="reasoning",
                        params={"goal": goal, "context": context},
                        expected_result="A truthful response or a clear explanation of the unavailable capability",
                        verification_method="response is generated without claiming device execution",
                    )
                ],
                estimated_time="unknown",
            )

        prompt = ChatPromptTemplate.from_template(
            "You are the Jarvis Task Planner for a Mobile AI Operating System. "
            "Decompose the user's goal into specific executable steps for an Android device.\n\n"
            "Action Types:\n"
            "- app_launch: Launching a specific app (e.g., Spotify, WhatsApp).\n"
            "- android_intent: System-level actions (e.g., Set volume, WiFi on/off).\n"
            "- reasoning: Processing information or generating content.\n"
            "- workflow: Chained actions across multiple apps.\n\n"
            "Goal: {goal}\n"
            "Context: {context}\n\n"
            "{format_instructions}\n"
            "Plan:"
        )

        input_data = {
            "goal": goal,
            "context": context,
            "format_instructions": self.parser.get_format_instructions()
        }

        chain = prompt | self.llm | self.parser
        plan = await chain.ainvoke(input_data)
        logger.info(f"Generated mobile plan for goal: {goal}")
        return plan
