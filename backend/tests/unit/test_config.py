"""Unit tests for config module."""

from app.config import AppConfig


def test_default_config_values():
    cfg = AppConfig()
    assert cfg.app_name == "Jarvis AI OS Backend"
    assert cfg.debug is False
    assert any("localhost:3000" in o for o in cfg.cors_origins)
    assert cfg.ws_ping_interval == 30
    assert cfg.models.embedding == "text-embedding-3-small"


def test_exact_host_is_allowed():
    cfg = AppConfig()
    assert cfg.is_allowed_proxy_url("https://api.openai.com/v1/chat/completions")
    assert cfg.is_allowed_proxy_url("https://api.anthropic.com/v1/messages")
    assert cfg.is_allowed_proxy_url("https://api.groq.com/openai/v1")


def test_host_suffix_attack_is_rejected():
    cfg = AppConfig()
    assert not cfg.is_allowed_proxy_url("https://api.openai.com.evil.example/v1")
    assert not cfg.is_allowed_proxy_url("https://evil.example/api.openai.com")
    assert not cfg.is_allowed_proxy_url("https://api.openai.com@evil.example/v1")


def test_non_http_schemes_are_rejected():
    cfg = AppConfig()
    assert not cfg.is_allowed_proxy_url("ftp://api.openai.com/v1")
    assert not cfg.is_allowed_proxy_url("file:///etc/passwd")
    assert not cfg.is_allowed_proxy_url("api.openai.com/v1")


def test_query_and_fragment_are_rejected():
    cfg = AppConfig()
    assert not cfg.is_allowed_proxy_url("https://api.openai.com/v1?target=evil")
    assert not cfg.is_allowed_proxy_url("https://api.openai.com/v1#fragment")


def test_local_servers_require_listed_port():
    cfg = AppConfig()
    assert cfg.is_allowed_proxy_url("http://localhost:11434/v1")
    assert cfg.is_allowed_proxy_url("http://127.0.0.1:11434/v1")
    assert not cfg.is_allowed_proxy_url("http://localhost:8000/v1")
    assert not cfg.is_allowed_proxy_url("https://localhost.evil.example/v1")


def test_empty_and_malformed_urls_are_rejected():
    cfg = AppConfig()
    assert not cfg.is_allowed_proxy_url("")
    assert not cfg.is_allowed_proxy_url(None)
    assert not cfg.is_allowed_proxy_url("https://")
    assert not cfg.is_allowed_proxy_url("https://api.openai.com:notaport/v1")
