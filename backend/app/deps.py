"""Shared FastAPI dependencies."""

from app.config import config
from app.knowledge import (
    NotionMCPConfig,
    ScopedNotionMCPSource,
    StreamableHTTPMCPCaller,
)
from app.providers import ProviderGateway

gateway = ProviderGateway()


def get_notion_source() -> ScopedNotionMCPSource:
    notion = config.notion
    if not notion.endpoint or not notion.token:
        return ScopedNotionMCPSource()
    caller = StreamableHTTPMCPCaller(notion.endpoint, notion.token)
    return ScopedNotionMCPSource(
        call=caller,
        config=NotionMCPConfig(
            allowed_page_ids=set(notion.allowed_page_ids),
            allowed_database_ids=set(notion.allowed_database_ids),
            allow_writes=notion.allow_writes,
            search_tool=notion.search_tool,
            get_tool=notion.get_tool,
            preview_write_tool=notion.preview_write_tool,
        ),
    )


def get_gateway() -> ProviderGateway:
    """Injection seam for routes and tests."""
    return gateway


async def close_gateway() -> None:
    await gateway.aclose()
