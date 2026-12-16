import pytest

from app.agents.planner import PlannerAgent
from app.knowledge.notion_mcp import NotionMCPConfig, ScopedNotionMCPSource
from app.knowledge.notion_mcp import StreamableHTTPMCPCaller
from app.models.task_contract import RiskClass


@pytest.mark.asyncio
async def test_instagram_enquiry_request_gets_read_only_workflow():
    planner = PlannerAgent()
    plan = await planner.create_plan("Check my Instagram DMs for product enquiries and collabs")

    assert [step.id for step in plan.steps] == [
        "instagram-open",
        "instagram-read",
        "instagram-classify",
        "instagram-report",
    ]
    assert plan.steps[1].params["mode"] == "read_only"
    assert all(step.risk_class == RiskClass.SAFE for step in plan.steps)


@pytest.mark.asyncio
async def test_notion_source_enforces_scope_before_read():
    calls = []

    async def call(method, payload):
        calls.append((method, payload))
        return {"result": {"id": "page-1", "title": "Products", "text": "FAQ"}}

    source = ScopedNotionMCPSource(
        call=call,
        config=NotionMCPConfig(allowed_page_ids={"page-1"}),
    )

    assert await source.get("outside-scope") is None
    assert calls == []
    item = await source.get("page-1")
    assert item is not None
    assert item.source == "notion"


@pytest.mark.asyncio
async def test_notion_writes_are_disabled_by_default():
    source = ScopedNotionMCPSource(
        call=lambda method, payload: None,
        config=NotionMCPConfig(allowed_page_ids={"page-1"}),
    )

    result = await source.preview_write("page-1", {"Status": "Reviewed"})
    assert result["allowed"] is False


def test_mcp_sse_response_parser_reads_json_event():
    response = StreamableHTTPMCPCaller._parse_sse('event: message\ndata: {"jsonrpc":"2.0","id":1}\n\n')
    assert response["id"] == 1
