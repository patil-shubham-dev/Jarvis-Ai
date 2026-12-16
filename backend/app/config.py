import os
from dataclasses import dataclass, field
from urllib.parse import urlparse

from dotenv import load_dotenv

load_dotenv()


@dataclass
class ModelConfig:
    embedding: str = "text-embedding-3-small"


@dataclass
class MemoryConfig:
    vector_dim: int = 1536
    top_k_recent: int = 3
    top_k_semantic: int = 5
    top_k_episodic: int = 3
    consolidation_interval_minutes: int = 10
    chroma_persist_dir: str = "./chroma_db"


@dataclass
class NotionConfig:
    endpoint: str = os.getenv("NOTION_MCP_ENDPOINT", "")
    token: str = os.getenv("NOTION_MCP_TOKEN", "")
    allowed_page_ids: list[str] = field(default_factory=lambda: _csv_env("NOTION_MCP_PAGE_IDS"))
    allowed_database_ids: list[str] = field(default_factory=lambda: _csv_env("NOTION_MCP_DATABASE_IDS"))
    allow_writes: bool = os.getenv("NOTION_MCP_ALLOW_WRITES", "false").lower() == "true"
    search_tool: str = os.getenv("NOTION_MCP_SEARCH_TOOL", "notion-search")
    get_tool: str = os.getenv("NOTION_MCP_GET_TOOL", "notion-fetch")
    preview_write_tool: str = os.getenv("NOTION_MCP_PREVIEW_WRITE_TOOL", "notion-preview-write")


def _csv_env(name: str) -> list[str]:
    return [item.strip() for item in os.getenv(name, "").split(",") if item.strip()]


@dataclass
class AppConfig:
    app_name: str = "Jarvis AI OS Backend"
    debug: bool = False
    cors_origins: list[str] = field(
        default_factory=lambda: os.getenv(
            "CORS_ORIGINS",
            "http://localhost:3000,http://localhost:8000,"
            "http://127.0.0.1:3000,http://127.0.0.1:8000",
        ).split(",")
    )
    ws_ping_interval: int = 30
    max_history: int = 50
    log_level: str = os.getenv("LOG_LEVEL", "INFO")
    android_bridge_token: str = os.getenv("ANDROID_BRIDGE_TOKEN", "")

    models: ModelConfig = field(default_factory=ModelConfig)
    memory: MemoryConfig = field(default_factory=MemoryConfig)
    notion: NotionConfig = field(default_factory=NotionConfig)

    ALLOWED_PROXY_DOMAINS: list[str] = field(
        default_factory=lambda: [
            "api.openai.com",
            "api.anthropic.com",
            "generativelanguage.googleapis.com",
            "api.groq.com",
            "api.mistral.ai",
            "openrouter.ai",
            "api.deepseek.com",
            "api.nvcf.nvidia.com",
            "localhost:11434",
            "127.0.0.1:11434",
        ]
    )

    def is_allowed_proxy_url(self, url: str) -> bool:
        """Exact host (and optional port) allowlist for user-supplied URLs.

        Substring matching would accept api.openai.com.evil.com, so the host
        must match a configured entry exactly. Local inference servers must be
        listed explicitly, including their port.
        """
        if not url or not isinstance(url, str):
            return False
        try:
            parsed = urlparse(url)
            if parsed.scheme not in ("http", "https"):
                return False
            if parsed.query or parsed.fragment:
                return False
            host = (parsed.hostname or "").lower()
            if not host or parsed.username or parsed.password:
                return False
            port = parsed.port
            for allowed in self.ALLOWED_PROXY_DOMAINS:
                allowed_host, _, allowed_port = allowed.lower().partition(":")
                if host != allowed_host:
                    continue
                if allowed_port and port != int(allowed_port):
                    continue
                return True
            return False
        except (ValueError, TypeError):
            return False


config = AppConfig()
