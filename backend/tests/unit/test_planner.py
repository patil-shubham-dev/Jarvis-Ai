"""Planner fallback behavior when no LLM is configured."""

import pytest

from app.agents.planner import PlannerAgent, TaskPlan


@pytest.mark.asyncio
async def test_create_plan_without_api_key_uses_template(monkeypatch):
    monkeypatch.delenv("OPENAI_API_KEY", raising=False)

    planner = PlannerAgent()
    plan = await planner.create_plan("Open Spotify and play jazz")

    assert planner.llm is None
    assert isinstance(plan, TaskPlan)
    assert plan.goal == "Open Spotify and play jazz"
    assert len(plan.steps) == 1
    assert plan.steps[0].action_type == "reasoning"
    assert "Open Spotify and play jazz" in plan.steps[0].description
