import asyncio
import json
import logging
import os
import uuid
from datetime import datetime

from fastapi import FastAPI, Request, WebSocket, WebSocketDisconnect
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field

from app.agents.orchestrator import AgentOrchestrator
from app.config import config
from app.database.vector_db import VectorDB
from app.deps import close_gateway, gateway, get_notion_source
from app.device_bridge import bridge_manager
from app.providers import ProviderError
from app.routes.knowledge import router as knowledge_router
from app.routes.providers import router as providers_router
from app.routes.proxy import router as proxy_router

logging.basicConfig(
    level=getattr(logging, config.log_level.upper(), logging.INFO),
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s"
)
logger = logging.getLogger(__name__)

MAX_REQUEST_BODY = 1_048_576
MAX_WS_MESSAGE_SIZE = 65536

# ─── WebSocket Message ─────────────────────────────────────────────

class WSMessage(BaseModel):
    text: str = Field(default="", max_length=MAX_WS_MESSAGE_SIZE)
    action: str = Field(default="", max_length=64)
    api_key: str | None = Field(default=None, max_length=1024)
    model: str | None = Field(default=None, max_length=128)

# ─── Database & Orchestrator ──────────────────────────────────────

db = VectorDB(persist_directory=config.memory.chroma_persist_dir)
orchestrator = AgentOrchestrator(db, get_notion_source())

# ─── Connection Manager ────────────────────────────────────────────

class ConnectionManager:
    def __init__(self):
        self.active_connections: dict[str, WebSocket] = {}
        self.sessions: dict[str, dict] = {}

    async def connect(self, websocket: WebSocket) -> str:
        await websocket.accept()
        session_id = str(uuid.uuid4())
        self.active_connections[session_id] = websocket
        self.sessions[session_id] = {
            "id": session_id,
            "connected_at": datetime.now().isoformat(),
            "messages_count": 0,
        }
        logger.info(f"WebSocket connected: {session_id}")
        return session_id

    async def disconnect(self, session_id: str):
        self.active_connections.pop(session_id, None)
        self.sessions.pop(session_id, None)
        logger.info(f"WebSocket disconnected: {session_id}")

    async def send(self, session_id: str, data: dict):
        ws = self.active_connections.get(session_id)
        if ws:
            try:
                await ws.send_text(json.dumps(data, default=str))
            except Exception:
                logger.exception(f"Send error [{session_id}]")
                await self.disconnect(session_id)

    async def broadcast(self, data: dict):
        for session_id in list(self.active_connections.keys()):
            await self.send(session_id, data)

manager = ConnectionManager()

# ─── FastAPI App ───────────────────────────────────────────────────

app = FastAPI(title=config.app_name, version="4.1.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=config.cors_origins,
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(providers_router)
app.include_router(proxy_router)
app.include_router(knowledge_router)
bridge_manager.token = config.android_bridge_token

@app.middleware("http")
async def limit_body_size(request: Request, call_next):
    content_length = request.headers.get("content-length")
    if content_length and int(content_length) > MAX_REQUEST_BODY:
        return JSONResponse(status_code=413, content={"error": "Request body too large"})
    return await call_next(request)

@app.exception_handler(Exception)
async def global_exception_handler(request: Request, exc: Exception):
    logger.exception(f"Unhandled error on {request.method} {request.url.path}")
    return JSONResponse(status_code=500, content={"error": "Internal server error"})

# ─── Health ────────────────────────────────────────────────────────

@app.get("/")
async def root():
    return {
        "name": config.app_name,
        "version": "4.1.0",
        "status": "running",
        "connections": len(manager.active_connections),
        "supported_providers": gateway.provider_ids(),
    }

@app.get("/api/health")
async def health():
    return {
        "status": "healthy",
        "timestamp": datetime.now().isoformat(),
        "active_connections": len(manager.active_connections),
        "android_bridge": {
            "enabled": bridge_manager.enabled,
            "connected_devices": bridge_manager.device_count,
        },
    }

# ─── Memory API ────────────────────────────────────────────────────

@app.get("/api/memories")
async def list_memories(query: str = "", limit: int = 50):
    limit = min(max(limit, 1), 500)
    try:
        if query:
            results = await db.search_conversations_async(query, n_results=limit)
        else:
            results = db.conversations.get(limit=limit)
        memories = []
        if results and results.get("ids") and results["ids"]:
            for i in range(len(results["ids"][0])):
                meta = results.get("metadatas", [{}])[0][i] if results.get("metadatas") else {}
                memories.append({
                    "id": results["ids"][0][i],
                    "text": results.get("documents", [[]])[0][i] if results.get("documents") else "",
                    "timestamp": meta.get("timestamp", ""),
                    "category": meta.get("category", "conversation"),
                    "module": meta.get("module", "chat"),
                    "importance": float(meta.get("importance", 0.7)),
                })
        return {"memories": memories}
    except Exception:
        logger.exception("Memory fetch error")
        return {"memories": []}

@app.delete("/api/memories")
async def clear_memories():
    try:
        db.conversations.delete(ids=db.conversations.get()["ids"])
        db.documents.delete(ids=db.documents.get()["ids"])
        return {"status": "cleared"}
    except Exception:
        logger.exception("Memory clear error")
        return {"error": "Failed to clear memories"}

# ─── WebSocket with True Streaming ─────────────────────────────────

async def _handle_websocket(websocket: WebSocket, track_user_message: bool = True):
    session_id = await manager.connect(websocket)

    async def on_event(event: dict):
        await manager.send(session_id, event)

    try:
        while True:
            raw = await websocket.receive_text()
            if len(raw) > MAX_WS_MESSAGE_SIZE:
                await manager.send(session_id, {"type": "error", "content": "Message too large"})
                continue

            try:
                data = WSMessage(**json.loads(raw))
            except (ValueError, TypeError):
                await manager.send(session_id, {"type": "error", "content": "Invalid message format"})
                continue

            if data.action == "ping":
                await manager.send(session_id, {"type": "pong"})
                continue

            if not data.text.strip():
                continue

            if track_user_message:
                session = manager.sessions.get(session_id, {})
                session["messages_count"] = session.get("messages_count", 0) + 1
                await manager.send(session_id, {
                    "type": "user_message",
                    "content": data.text,
                    "timestamp": datetime.now().isoformat(),
                })

            await manager.send(session_id, {
                "type": "stream_start",
                "content": "",
                "timestamp": datetime.now().isoformat(),
            })

            api_key = data.api_key or gateway.env_api_key()

            if api_key:
                history = [
                    {
                        "role": "system",
                        "content": (
                            "You are Jarvis, a premium AI OS assistant. "
                            "Be concise and helpful."
                        ),
                    },
                    {"role": "user", "content": data.text},
                ]

                token_count = 0

                async def on_token(content: str):
                    nonlocal token_count
                    token_count += 1
                    await manager.send(session_id, {
                        "type": "stream_token",
                        "content": content,
                        "done": False,
                        "index": token_count,
                    })

                try:
                    async for token in gateway.stream_chat(
                        api_key, data.model, history
                    ):
                        await on_token(token)
                except ProviderError as exc:
                    logger.warning("Streaming failed: %s", exc)
                    await manager.send(session_id, {
                        "type": "error",
                        "content": f"Streaming failed: {exc}",
                    })
                except Exception:
                    logger.exception("Streaming error")
                    await manager.send(session_id, {
                        "type": "error",
                        "content": "Streaming failed",
                    })
            else:
                try:
                    response = await orchestrator.process_message_stream(
                        session_id=session_id,
                        text=data.text,
                        on_event=on_event,
                    )
                    if not response:
                        response = "I'm ready to help. What would you like me to do?"
                    chunk_size = 3
                    for i in range(0, len(response), chunk_size):
                        chunk = response[i:i + chunk_size]
                        await manager.send(session_id, {
                            "type": "stream_token",
                            "content": chunk,
                            "done": False,
                        })
                        await asyncio.sleep(0.008)
                except Exception as e:
                    logger.exception("Orchestrator processing failed")
                    await manager.send(session_id, {"type": "error", "content": f"Processing failed: {e!s}"})

            await manager.send(session_id, {
                "type": "stream_end",
                "content": "",
                "done": True,
                "timestamp": datetime.now().isoformat(),
            })

    except WebSocketDisconnect:
        logger.info(f"Client disconnected: {session_id}")
    except Exception:
        logger.exception(f"WebSocket error [{session_id}]")
        try:
            await manager.send(session_id, {
                "type": "error",
                "content": "An internal error occurred. Please try again.",
            })
        except Exception:  # the socket may already be closed
            logger.debug("Could not deliver WebSocket error [%s]", session_id, exc_info=True)
    finally:
        await manager.disconnect(session_id)

@app.websocket("/ws/chat")
async def websocket_endpoint(websocket: WebSocket):
    await _handle_websocket(websocket, track_user_message=True)

@app.websocket("/ws/stream")
async def websocket_stream(websocket: WebSocket):
    await _handle_websocket(websocket, track_user_message=False)


@app.websocket("/ws/android")
async def android_bridge_endpoint(websocket: WebSocket):
    """Register one Android executor and relay correlated action results."""
    await websocket.accept()
    device_id = ""
    try:
        if not bridge_manager.enabled:
            await websocket.send_json({"type": "error", "error": "Android bridge is disabled"})
            return
        registration = json.loads(await websocket.receive_text())
        if registration.get("type") != "register" or not bridge_manager.authenticate(registration.get("token", "")):
            await websocket.send_json({"type": "error", "error": "Android bridge authentication failed"})
            return
        device_id = str(registration.get("device_id", "")).strip()
        if not device_id or len(device_id) > 128:
            await websocket.send_json({"type": "error", "error": "A valid device_id is required"})
            return
        await bridge_manager.register(device_id, websocket)
        await websocket.send_json({"type": "registered", "device_id": device_id})
        while True:
            message = json.loads(await websocket.receive_text())
            if message.get("type") == "result":
                await bridge_manager.handle_result(device_id, message)
            elif message.get("type") == "ping":
                await websocket.send_json({"type": "pong"})
    except WebSocketDisconnect:
        pass
    except Exception:
        logger.exception("Android bridge connection failed")
    finally:
        if device_id:
            await bridge_manager.unregister(device_id, websocket)

@app.on_event("startup")
async def startup():
    logger.info(f"Starting {config.app_name} v4.1.0")
    logger.info("API key: BYOK (Bring Your Own Key) — keys sent from frontend")
    from app.tools import ToolRegistry
    for name, status in ToolRegistry().list_tools().items():
        logger.info(f"  - {name}: {status}")

@app.on_event("shutdown")
async def shutdown():
    logger.info("Shutting down...")
    await orchestrator.shutdown()
    await close_gateway()

if __name__ == "__main__":
    import uvicorn
    host = os.getenv("HOST", "127.0.0.1")
    port = int(os.getenv("PORT", "8000"))
    uvicorn.run(
        "app.main:app",
        host=host,
        port=port,
        reload=os.getenv("DEBUG", "false").lower() == "true",
        log_level=config.log_level.lower(),
    )
