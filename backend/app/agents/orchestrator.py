import asyncio
import logging
import uuid
from collections.abc import Callable
from datetime import datetime
from typing import Any

from app.agents.base import BaseAgent
from app.agents.conversation import ConversationAgent
from app.agents.memory import MemoryAgent
from app.agents.planner import PlannerAgent
from app.config import config
from app.database.vector_db import VectorDB
from app.knowledge.base import KnowledgeSource
from app.models.agent import AgentState, Plan, PlanStep
from app.models.intent import IntentCategory, IntentClassification

logger = logging.getLogger(__name__)

class AgentOrchestrator(BaseAgent):
    def __init__(self, db: VectorDB | None = None, knowledge_source: KnowledgeSource | None = None):
        super().__init__("orchestrator")
        self.db = db or VectorDB()
        self.memory_agent = MemoryAgent(self.db, knowledge_source)
        self.conversation_agent = ConversationAgent()
        self.planner_agent = PlannerAgent()
        self._event_handlers: dict[str, list[Callable]] = {}
        self.active_tasks: dict[str, asyncio.Task] = {}

    def on(self, event_type: str, handler: Callable):
        if event_type not in self._event_handlers:
            self._event_handlers[event_type] = []
        self._event_handlers[event_type].append(handler)

    def _clear_handlers(self):
        self._event_handlers.clear()

    async def _emit(self, event_type: str, data: dict[str, Any]):
        handlers = self._event_handlers.get(event_type, [])
        for handler in handlers:
            try:
                await handler({"type": event_type, **data})
            except Exception as exc:  # noqa: BLE001 - isolate event handler failures
                logger.error("Event handler failed for %s: %s", event_type, exc)

    async def process_message(self, session_id: str, text: str,
                              on_event: Callable | None = None) -> str:
        try:
            if not text or not text.strip():
                return self._fallback_response(text)

            if on_event:
                self.on("thought", on_event)
                self.on("plan", on_event)
                self.on("step", on_event)
                self.on("tool", on_event)
                self.on("stream", on_event)

            self.state = AgentState.THINKING
            self.think("Analyzing user intent...")
            await self._emit("thought", {"agent": "orchestrator", "content": "Analyzing intent..."})

            intent = await self._classify_intent(text)
            if intent is None:
                return self._fallback_response(text)

            logger.info(f"Intent: {intent.category} (confidence: {intent.confidence:.2f})")

            plan = None
            if intent.category in [
                IntentCategory.WORKFLOW_EXECUTION,
                IntentCategory.APP_AUTOMATION,
                IntentCategory.DEVICE_CONTROL
            ]:
                plan = await self._create_and_execute_plan(text, intent)

            context = await self._retrieve_memory(text, intent)

            self.state = AgentState.THINKING
            self.think("Generating response...")
            await self._emit("thought", {"agent": "orchestrator", "content": "Generating response..."})

            response = await self.conversation_agent.generate_response(
                text, intent,
                {"context": context, "plan": plan.model_dump() if plan else None}
            )

            await self._store_memory(text, response, intent)

            self.state = AgentState.COMPLETED
            return response
        finally:
            self._clear_handlers()

    async def process_message_stream(self, session_id: str, text: str,
                                      on_event: Callable | None = None) -> str:
        full_response = await self.process_message(session_id, text, on_event)
        return full_response

    async def _classify_intent(self, text: str) -> IntentClassification | None:
        try:
            intent = await self.conversation_agent.classify_intent(text)
            return intent
        except Exception as exc:  # noqa: BLE001 - classification failures fall back to casual
            logger.error("Intent classification failed: %s", exc)
            return IntentClassification(
                category=IntentCategory.CASUAL,
                confidence=1.0,
                reasoning="Fallback due to error"
            )

    async def _create_and_execute_plan(self, text: str,
                                        intent: IntentClassification) -> Plan | None:
        self.state = AgentState.PLANNING
        self.think(f"Creating plan for {intent.category}...")
        await self._emit("plan", {"content": f"Creating plan for: {intent.category}", "steps": []})

        try:
            task_plan = await self.planner_agent.create_plan(text, {"intent": intent.category})

            plan = Plan(
                id=str(uuid.uuid4()),
                goal=text,
                steps=[
                    PlanStep(id=s.id, description=s.description,
                             action_type=s.action_type, params=s.params,
                             risk_class=s.risk_class,
                             requires_approval=s.requires_approval,
                             reversible=s.reversible,
                             expected_result=s.expected_result,
                             verification_method=s.verification_method)
                    for s in task_plan.steps
                ]
            )

            await self._emit("plan", {
                "plan_id": plan.id,
                "goal": plan.goal,
                "steps": [s.model_dump() for s in plan.steps]
            })

            plan = await self._execute_plan_steps(plan)
            return plan

        except Exception as exc:  # noqa: BLE001 - planning failures return a controlled fallback
            logger.error("Planning failed: %s", exc)
            await self._emit("plan", {"error": str(exc)})
            return None

    async def _execute_plan_steps(self, plan: Plan) -> Plan:
        self.state = AgentState.EXECUTING
        self.think(f"Executing {len(plan.steps)} steps...")

        for i, step in enumerate(plan.steps):
            step.started_at = datetime.now()
            step.status = "running"

            await self._emit("step", {
                "step_id": step.id,
                "description": step.description,
                "action_type": step.action_type,
                "index": i,
                "total": len(plan.steps),
                "status": "started"
            })

            self.think(f"Step {i + 1}/{len(plan.steps)}: {step.description}")

            try:
                result = await self._execute_step(step)
                step.status = "completed" if result.get("success") else "failed"
                step.result = result.get("output")
                step.verification = result.get("verification", "not_started")
                step.simulated = result.get("simulated", False)
                if not result.get("success"):
                    step.error = result.get("error")
            except Exception as exc:  # noqa: BLE001 - record step failure without aborting the run
                step.status = "failed"
                step.error = str(exc)

            step.completed_at = datetime.now()

            await self._emit("step", {
                "step_id": step.id,
                "description": step.description,
                "status": step.status,
                "result": step.result,
                "error": step.error,
                "duration_ms": (
                    (step.completed_at - step.started_at).total_seconds() * 1000
                    if step.started_at and step.completed_at else 0
                )
            })

            if step.status == "failed":
                logger.warning(f"Step {step.id} failed: {step.error}")
                if not await self._should_continue_after_failure(plan, i):
                    plan.status = "failed"
                    plan.error = f"Step {step.id} failed: {step.error}"
                    return plan

        plan.status = "completed"
        plan.completed_at = datetime.now()

        await self._emit("plan", {
            "plan_id": plan.id,
            "status": "completed",
            "steps": [s.model_dump() for s in plan.steps]
        })

        return plan

    async def _execute_step(self, step: PlanStep) -> dict[str, Any]:
        from app.tools import ToolRegistry
        registry = ToolRegistry()

        tool_name = step.action_type
        if tool_name in ["android_intent", "app_launch", "device_control"] or tool_name == "android_workflow":
            tool_name = "android_bridge"
        elif tool_name == "reasoning":
            return {
                "success": True,
                "output": step.description,
                "verification": "passed",
                "simulated": False,
            }

        try:
            result = await registry.execute(tool_name, step.params)
            if isinstance(result, dict):
                return result
            return {"success": True, "output": str(result), "verification": "unavailable"}
        except KeyError:
            return {
                "success": False,
                "error": f"Tool '{tool_name}' is not registered; Jarvis did not execute the step",
                "verification": "unavailable",
                "simulated": True,
            }
        except Exception as exc:  # noqa: BLE001 - tool failures return a structured step result
            return {"success": False, "error": str(exc)}

    async def _should_continue_after_failure(self, plan: Plan, failed_index: int) -> bool:
        remaining = [s for i, s in enumerate(plan.steps) if i > failed_index]
        return len(remaining) > 0

    async def _retrieve_memory(self, text: str, intent: IntentClassification) -> str:
        memory_types = [
            IntentCategory.MEMORY_RETRIEVAL,
            IntentCategory.QUESTION,
            IntentCategory.FOLLOW_UP,
            IntentCategory.CASUAL
        ]
        if intent.category not in memory_types:
            return ""

        await self._emit("thought", {"agent": "memory", "content": "Recalling memories..."})

        recent = await self.memory_agent.retrieve_context(text, limit=config.memory.top_k_recent)
        semantic = await self.memory_agent.search_knowledge(text, limit=config.memory.top_k_semantic)
        external = await self.memory_agent.search_external_knowledge(text, limit=config.memory.top_k_semantic)

        context_parts = []
        if recent:
            context_parts.append("--- Recent ---\n" + recent)
        if semantic:
            context_parts.append("--- Knowledge ---\n" + semantic)
        if external:
            context_parts.append("--- Approved Notion Knowledge ---\n" + external)

        result = "\n\n".join(context_parts)

        await self._emit("stream", {
            "type": "verification",
            "stage": "memory",
            "sources": len(context_parts),
            "status": "complete"
        })

        return result

    async def _store_memory(self, text: str, response: str, intent: IntentClassification):
        memory_id = str(uuid.uuid4())
        await self.memory_agent.store_memory(
            text=f"User: {text}\nJarvis: {response}",
            metadata={
                "timestamp": datetime.now().isoformat(),
                "category": intent.category,
                "confidence": intent.confidence
            },
            id=memory_id
        )

    def _fallback_response(self, text: str) -> str:
        return "I'm having trouble processing that request. Could you rephrase it?"

    async def shutdown(self):
        for task in self.active_tasks.values():
            task.cancel()
        self.active_tasks.clear()
