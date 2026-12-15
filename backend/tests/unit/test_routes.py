"""Route tests mount the routers without importing Chroma or app.main."""

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.deps import get_gateway
from app.providers import (
    ModelList,
    ProviderDescriptor,
    ProviderError,
    UnknownProvider,
)
from app.providers import (
    TestResult as ConnectionTestResult,
)
from app.routes.providers import router as providers_router
from app.routes.proxy import router as proxy_router

DESCRIPTOR = ProviderDescriptor(
    id="openai",
    name="OpenAI",
    protocol="openai",
    base_url="https://api.openai.com/v1",
    auth_header="Authorization",
    auth_prefix="Bearer ",
    key_pattern="^sk-",
    default_model="gpt-4o-mini",
)


class FakeGateway:
    def __init__(self):
        self.env_key = ""
        self.chat_result = {"choices": [{"message": {"content": "hi"}}]}
        self.test_result = ConnectionTestResult(
            success=True,
            provider="openai",
            model="gpt-4o-mini",
            content="OK",
        )
        self.models = ModelList(
            models=[{"id": "gpt-4o-mini", "name": "GPT-4o Mini", "provider": "openai"}],
            source="fallback",
        )
        self.last_chat = None
        self.last_spec = None
        self.last_test_spec = None
        self.last_embed = None

    def identify(self, api_key):
        return "openai" if api_key.startswith("sk-") else None

    def descriptor(self, provider_id):
        if provider_id != "openai":
            raise UnknownProvider(f"Unknown provider: {provider_id}")
        return DESCRIPTOR

    def descriptors(self):
        return [DESCRIPTOR]

    def env_api_key(self):
        return self.env_key

    async def list_models(self, api_key, provider_id=None):
        return self.models

    async def test_connection(self, api_key, spec=None):
        self.last_test_spec = spec
        return self.test_result

    async def complete_chat(self, api_key, model, messages, spec=None):
        self.last_chat = (api_key, model, messages)
        self.last_spec = spec
        return self.chat_result

    async def embed(self, api_key, model, text, spec=None):
        self.last_embed = (model, text, spec)
        return {"data": [{"embedding": [0.1, 0.2]}]}


@pytest.fixture
def client():
    app = FastAPI()
    app.include_router(providers_router)
    app.include_router(proxy_router)
    fake = FakeGateway()
    app.dependency_overrides[get_gateway] = lambda: fake
    with TestClient(app) as test_client:
        test_client.fake = fake
        yield test_client


class TestProviderRoutes:
    def test_lists_public_descriptors(self, client):
        response = client.get("/api/providers")
        assert response.status_code == 200
        body = response.json()
        assert body["providers"] == [DESCRIPTOR.to_public_dict()]
        assert body["custom"] == {
            "enabled": True,
            "protocols": ["openai", "anthropic", "google"],
        }

    def test_detects_known_provider(self, client):
        response = client.post("/api/providers/detect", json={"api_key": "sk-test"})
        assert response.json() == {"provider": "openai", "name": "OpenAI"}

    def test_reports_unknown_provider(self, client):
        response = client.post("/api/providers/detect", json={"api_key": "nope"})
        assert response.status_code == 200
        assert response.json()["provider"] is None

    def test_model_listing_reports_source(self, client):
        response = client.post(
            "/api/providers/models", json={"api_key": "sk-test", "provider": "openai"}
        )
        assert response.status_code == 200
        body = response.json()
        assert body["provider"] == "openai"
        assert body["source"] == "fallback"
        assert body["models"][0]["id"] == "gpt-4o-mini"


class TestProxyRoutes:
    def test_chat_requires_key(self, client):
        response = client.post("/api/proxy/chat", json={"messages": []})
        assert response.status_code == 200
        assert response.json() == {"error": "No API key provided"}

    def test_chat_uses_env_key(self, client):
        client.fake.env_key = "sk-env"
        response = client.post(
            "/api/proxy/chat",
            json={
                "messages": [{"role": "user", "content": "hi"}],
            },
        )
        assert response.status_code == 200
        assert response.json()["choices"][0]["message"]["content"] == "hi"
        assert client.fake.last_chat[0] == "sk-env"

    def test_chat_rejects_unknown_base_url(self, client):
        response = client.post(
            "/api/proxy/chat",
            json={
                "api_key": "sk-test",
                "base_url": "https://api.openai.com.evil.example/v1",
                "model": "gpt-4o",
                "messages": [],
            },
        )
        assert response.status_code == 422

    def test_chat_custom_provider_requires_model(self, client):
        response = client.post(
            "/api/proxy/chat",
            json={
                "api_key": "sk-test",
                "base_url": "http://127.0.0.1:11434/v1",
                "messages": [],
            },
        )
        assert response.status_code == 200
        assert response.json() == {
            "error": "model is required for a custom provider"
        }

    def test_chat_custom_provider_passes_spec(self, client):
        response = client.post(
            "/api/proxy/chat",
            json={
                "api_key": "local-key",
                "base_url": "http://127.0.0.1:11434/v1",
                "model": "llama3",
                "messages": [{"role": "user", "content": "hi"}],
                "extra_headers": {"X-Org": "jarvis"},
            },
        )
        assert response.status_code == 200
        spec = client.fake.last_spec
        assert spec.base_url == "http://127.0.0.1:11434/v1"
        assert spec.extra_headers == {"X-Org": "jarvis"}

    def test_chat_rejects_reserved_custom_header(self, client):
        response = client.post(
            "/api/proxy/chat",
            json={
                "api_key": "local-key",
                "base_url": "http://127.0.0.1:11434/v1",
                "model": "llama3",
                "messages": [],
                "extra_headers": {"Host": "evil.example"},
            },
        )
        assert response.status_code == 422

    def test_chat_returns_provider_error(self, client):
        def fail(*args, **kwargs):
            raise ProviderError("upstream exploded")

        client.fake.complete_chat = fail
        response = client.post(
            "/api/proxy/chat",
            json={"api_key": "sk-test", "messages": []},
        )
        assert response.status_code == 200
        assert response.json() == {"error": "Proxy request failed: upstream exploded"}

    def test_connection_test_success(self, client):
        response = client.post("/api/proxy/test", json={"api_key": "sk-test"})
        assert response.status_code == 200
        assert response.json() == {
            "success": True,
            "provider": "openai",
            "model": "gpt-4o-mini",
            "response": "OK",
        }

    def test_connection_test_failure(self, client):
        client.fake.test_result = ConnectionTestResult(success=False, error="bad key")
        response = client.post("/api/proxy/test", json={"api_key": "sk-test"})
        assert response.json() == {"success": False, "error": "bad key"}

    def test_connection_test_custom_requires_model(self, client):
        response = client.post(
            "/api/proxy/test",
            json={
                "api_key": "local-key",
                "base_url": "http://127.0.0.1:11434/v1",
            },
        )
        assert response.json() == {
            "success": False,
            "error": "model is required for a custom provider",
        }

    def test_connection_test_custom_passes_model(self, client):
        response = client.post(
            "/api/proxy/test",
            json={
                "api_key": "local-key",
                "base_url": "http://127.0.0.1:11434/v1",
                "model": "llama3",
            },
        )
        assert response.status_code == 200
        assert client.fake.last_test_spec.model == "llama3"

    def test_embeddings_require_key(self, client):
        response = client.post("/api/proxy/embeddings", json={"input": "hi"})
        assert response.json() == {"error": "No API key provided."}

    def test_embeddings_use_default_model(self, client):
        client.fake.env_key = "sk-env"
        response = client.post(
            "/api/proxy/embeddings", json={"input": "hello"}
        )
        assert response.status_code == 200
        assert response.json()["data"][0]["embedding"] == [0.1, 0.2]
        assert client.fake.last_embed[0] == "text-embedding-3-small"
