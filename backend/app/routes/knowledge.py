import logging

from fastapi import APIRouter, Query

from app.deps import get_notion_source

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/knowledge", tags=["knowledge"])


@router.get("/notion/status")
async def notion_status():
    source = get_notion_source()
    return {"source": source.name, "status": source.status.value}


@router.get("/notion/search")
async def notion_search(query: str = Query(min_length=1, max_length=500), limit: int = 5):
    source = get_notion_source()
    results = await source.search(query, min(max(limit, 1), 25))
    return {"source": source.name, "status": source.status.value, "results": [item.model_dump() for item in results]}
