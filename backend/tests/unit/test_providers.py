"""Behavior tests for the provider gateway.

Public operations are the contract. One invariant test deliberately imports
the private catalog to keep the implementation internally consistent.
"""

import json

import httpx
import pytest

from app.config import AppConfig
from app.providers import (
    InvalidProviderSpec,
    ProviderError,
    ProviderGateway,
    ProviderNotDetected,
    ProviderSpec,
    UnknownProvider,
)
from app.providers import catalog as provider_catalog

OPENAI_SSE = (
    b'data: {"choices":[{"delta":{"content":"Hel"}}]}\n\n'
    b'data: {"choices":[{"delta":{"content":"lo"}}]}\n\n'
    b"data: [DONE]\n\n"
)
ANTHROPIC_SSE = (
    b'event: content_block_delta\n'
    b'data: {"type":"content_block_delta","delta":{"text":"Hi"}}\n\n'
    b'event: message_stop\ndata: {"type":"message_stop"}\n\n'
)
GOOGLE_SSE = (
    b'data: {"candidates":[{"content":{"parts":[{"text":"He"}]}}]}\n\n'
    b'data: {"candidates":[{"content":{"parts":[{"text":"llo"}]}}]}\n\n'
)

ENV_KEYS = {
    "openai": "OPENAI_API_KEY",
    "anthropic": "ANTHROPIC_API_KEY",
    "google": "GOOGLE_API_KEY",
    "groq": "GROQ_API_KEY",
    "mistral": "MISTRAL_API_KEY",
    "openrouter": "OPENROUTER_API_KEY",
    "deepseek": "DEEPSEEK_API_KEY",
    "nvidia": "NVIDIA_API_KEY",
}


class TestDetection:
    @pytest.mark.parametrize(
        "api_key,expected",
        [
            ("sk-proj-abc123", "openai"),
            ("sk-abc123def456", "openai"),
            ("sk-ant-abc123", "anthropic"),
            ("AIzaSyABC123def456", "google"),
            ("gsk_abc123", "groq"),
            ("sk-deepseek-abc123", "deepseek"),
            ("sk-or-v1-abc123", "openrouter"),
            ("sk-or-abc123", "openrouter"),
            ("a" * 32, "mistral"),
            ("nvapi-abc123", "nvidia"),
        ],
    )
    def test_identifies_catalog_keys(self, api_key, expected):
        assert ProviderGateway().identify(api_key) == expected

    @pytest.mark.parametrize("api_key", ["", None, "unknown-prefix-abc", "short"])
    def test_rejects_unknown_keys(self, api_key):
        assert ProviderGateway().identify(api_key) is None

    def test_broad_sk_prefix_falls_back_to_openai(self):
        assert ProviderGateway().identify("sk-something-unknown") == "openai"


class TestDescriptors:
    def test_public_descriptors_are_portable(self):
        descriptors = ProviderGateway().descriptors()
        assert {d.id for d in descriptors} == set(ENV_KEYS)

        for descriptor in descriptors:
            public = descriptor.to_public_dict()
            assert set(public) == {
                "id",
                "name",
                "protocol",
                "base_url",
                "auth",
                "key_pattern",
                "default_model",
            }
            assert public["auth"]["header"] == descriptor.auth_header
            assert public["id"] == descriptor.id
            assert "API_KEY" not in json.dumps(public)

    def test_unknown_descriptor_raises(self):
        with pytest.raises(UnknownProvider):
            ProviderGateway().descriptor("ghost")

    def test_env_key_uses_catalog_precedence(self, monkeypatch):
        for env_name in ENV_KEYS.values():
            monkeypatch.delenv(env_name, raising=False)
        monkeypatch.setenv("ANTHROPIC_API_KEY", "sk-ant-env")
        monkeypatch.setenv("OPENAI_API_KEY", "sk-openai-env")

        assert ProviderGateway().env_api_key() == "sk-openai-env"

    def test_env_key_returns_empty_without_catalog_keys(self, monkeypatch):
        for env_name in ENV_KEYS.values():
            monkeypatch.delenv(env_name, raising=False)
        assert ProviderGateway().env_api_key() == ""


class TestModelListing:
    @pytest.mark.asyncio
    async def test_openai_models_are_parsed_and_filtered(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["auth"] = request.headers["Authorization"]
            return httpx.Response(
                200,
                json={
                    "data": [
                        {"id": "gpt-4o"},
                        {"id": "text-embedding-3-small"},
                        {"id": "whisper-1"},
                    ]
                },
            )

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).list_models("sk-proj-test")

        assert seen["url"] == "https://api.openai.com/v1/models"
        assert seen["auth"] == "Bearer sk-proj-test"
        assert result.source == "remote"
        assert [model["id"] for model in result.models] == ["gpt-4o"]

    @pytest.mark.asyncio
    async def test_anthropic_models_use_display_names(self):
        seen = {}

        def handler(request):
            seen["headers"] = dict(request.headers)
            return httpx.Response(
                200,
                json={
                    "data": [
                        {"id": "claude-sonnet-4", "display_name": "Claude Sonnet 4"}
                    ]
                },
            )

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).list_models("sk-ant-test")

        assert result.source == "remote"
        assert result.models == [
            {
                "id": "claude-sonnet-4",
                "name": "Claude Sonnet 4",
                "provider": "anthropic",
            }
        ]
        assert seen["headers"]["x-api-key"] == "sk-ant-test"
        assert seen["headers"]["anthropic-version"] == "2023-06-01"

    @pytest.mark.asyncio
    async def test_google_models_filter_by_generate_content(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["key"] = request.headers["x-goog-api-key"]
            return httpx.Response(
                200,
                json={
                    "models": [
                        {
                            "name": "models/gemini-2.0-flash",
                            "displayName": "Gemini 2.0 Flash",
                            "supportedGenerationMethods": ["generateContent"],
                        },
                        {
                            "name": "models/text-embedding-004",
                            "supportedGenerationMethods": ["embedContent"],
                        },
                    ]
                },
            )

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).list_models("AIza-test")

        assert seen["url"] == "https://generativelanguage.googleapis.com/v1beta/models"
        assert seen["key"] == "AIza-test"
        assert result.source == "remote"
        assert [model["id"] for model in result.models] == ["gemini-2.0-flash"]

    @pytest.mark.asyncio
    async def test_http_failure_falls_back_to_catalog_models(self):
        def handler(request):
            return httpx.Response(500, json={"error": "down"})

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).list_models("sk-proj-test")

        assert result.source == "fallback"
        assert result.models
        assert all(model["provider"] == "openai" for model in result.models)

    @pytest.mark.asyncio
    async def test_transport_failure_falls_back_to_catalog_models(self):
        def handler(request):
            raise httpx.ConnectError("boom", request=request)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).list_models("AIza-test")

        assert result.source == "fallback"
        assert result.models

    @pytest.mark.asyncio
    async def test_undetected_key_raises(self):
        with pytest.raises(ProviderNotDetected):
            await ProviderGateway().list_models("unknown-prefix")

    @pytest.mark.asyncio
    async def test_unknown_provider_raises(self):
        with pytest.raises(UnknownProvider):
            await ProviderGateway().list_models("sk-test", "ghost")


class TestStreaming:
    @pytest.mark.asyncio
    async def test_openai_stream_uses_descriptor_defaults(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["headers"] = dict(request.headers)
            seen["body"] = json.loads(request.content)
            return httpx.Response(200, content=OPENAI_SSE)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            gateway = ProviderGateway(client)
            tokens = [
                token
                async for token in gateway.stream_chat(
                    "sk-proj-test", None, [{"role": "user", "content": "hi"}]
                )
            ]

        assert tokens == ["Hel", "lo"]
        assert seen["url"] == "https://api.openai.com/v1/chat/completions"
        assert seen["headers"]["authorization"] == "Bearer sk-proj-test"
        assert seen["body"]["model"] == "gpt-4o-mini"
        assert seen["body"]["stream"] is True

    @pytest.mark.asyncio
    async def test_anthropic_stream_moves_system_prompt(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["headers"] = dict(request.headers)
            seen["body"] = json.loads(request.content)
            return httpx.Response(200, content=ANTHROPIC_SSE)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            gateway = ProviderGateway(client)
            tokens = [
                token
                async for token in gateway.stream_chat(
                    "sk-ant-test",
                    "claude-sonnet-4",
                    [
                        {"role": "system", "content": "Be terse"},
                        {"role": "user", "content": "hi"},
                    ],
                )
            ]

        assert tokens == ["Hi"]
        assert seen["url"] == "https://api.anthropic.com/v1/messages"
        assert seen["headers"]["x-api-key"] == "sk-ant-test"
        assert seen["headers"]["anthropic-version"] == "2023-06-01"
        assert seen["body"]["system"] == "Be terse"
        assert seen["body"]["messages"] == [{"role": "user", "content": "hi"}]
        assert seen["body"]["stream"] is True

    @pytest.mark.asyncio
    async def test_google_stream_maps_roles_and_system(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["body"] = json.loads(request.content)
            return httpx.Response(200, content=GOOGLE_SSE)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            gateway = ProviderGateway(client)
            tokens = [
                token
                async for token in gateway.stream_chat(
                    "AIza-test",
                    "gemini-2.0-flash",
                    [
                        {"role": "system", "content": "Be terse"},
                        {"role": "user", "content": "hi"},
                        {"role": "assistant", "content": "hello"},
                    ],
                )
            ]

        assert tokens == ["He", "llo"]
        assert "streamGenerateContent" in seen["url"]
        assert "gemini-2.0-flash" in seen["url"]
        assert seen["body"]["systemInstruction"] == {"parts": [{"text": "Be terse"}]}
        assert [item["role"] for item in seen["body"]["contents"]] == ["user", "model"]

    @pytest.mark.asyncio
    async def test_stream_error_status_raises_provider_error(self):
        def handler(request):
            return httpx.Response(401, content=b'{"error":"bad key"}')

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            gateway = ProviderGateway(client)
            with pytest.raises(ProviderError) as excinfo:
                async for _ in gateway.stream_chat(
                    "sk-proj-test", "gpt-4o", [{"role": "user", "content": "hi"}]
                ):
                    pass

        assert excinfo.value.status_code == 401

    @pytest.mark.asyncio
    async def test_custom_spec_stream_uses_exact_base_url_and_headers(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["headers"] = dict(request.headers)
            seen["body"] = json.loads(request.content)
            return httpx.Response(200, content=OPENAI_SSE)

        spec = ProviderSpec(
            protocol="openai",
            base_url="http://127.0.0.1:11434/v1",
            auth_header="Authorization",
            auth_prefix="Token ",
            model="llama3",
            extra_headers={"X-Org": "jarvis"},
        )
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            gateway = ProviderGateway(client)
            tokens = [
                token
                async for token in gateway.stream_chat(
                    "local-key", None, [{"role": "user", "content": "hi"}], spec
                )
            ]

        assert tokens == ["Hel", "lo"]
        assert seen["url"] == "http://127.0.0.1:11434/v1/chat/completions"
        assert seen["headers"]["authorization"] == "Token local-key"
        assert seen["headers"]["x-org"] == "jarvis"
        assert seen["body"]["model"] == "llama3"


class TestCompletionAndTesting:
    @pytest.mark.asyncio
    async def test_openai_test_connection_extracts_text(self):
        def handler(request):
            return httpx.Response(
                200,
                json={"choices": [{"message": {"content": "OK"}}]},
            )

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).test_connection("sk-proj-test")

        assert result.success is True
        assert result.provider == "openai"
        assert result.model == "gpt-4o-mini"
        assert result.content == "OK"

    @pytest.mark.asyncio
    async def test_anthropic_test_connection_joins_text_blocks(self):
        def handler(request):
            return httpx.Response(
                200,
                json={
                    "content": [
                        {"type": "text", "text": "O"},
                        {"type": "text", "text": "K"},
                    ]
                },
            )

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).test_connection("sk-ant-test")

        assert result.success is True
        assert result.content == "OK"

    @pytest.mark.asyncio
    async def test_custom_test_connection_uses_spec_model(self):
        seen = {}

        def handler(request):
            seen["body"] = json.loads(request.content)
            seen["headers"] = dict(request.headers)
            return httpx.Response(200, json={"choices": [{"message": {"content": "OK"}}]})

        spec = ProviderSpec(
            protocol="openai",
            base_url="http://127.0.0.1:11434/v1",
            model="llama3",
            extra_headers={"X-Org": "jarvis"},
        )
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).test_connection("local-key", spec)

        assert result.success is True
        assert result.provider == "custom"
        assert seen["body"]["model"] == "llama3"
        assert seen["headers"]["x-org"] == "jarvis"

    @pytest.mark.asyncio
    async def test_failed_test_connection_returns_error(self):
        def handler(request):
            return httpx.Response(500, text="nope")

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).test_connection("sk-proj-test")

        assert result.success is False
        assert "500" in result.error

    @pytest.mark.asyncio
    async def test_invalid_json_response_raises_provider_error(self):
        def handler(request):
            return httpx.Response(200, text="not json")

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            with pytest.raises(ProviderError):
                await ProviderGateway(client).complete_chat(
                    "sk-proj-test", "gpt-4o", [{"role": "user", "content": "hi"}]
                )


class TestCustomSpecValidation:
    def test_custom_spec_requires_base_url(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test", "gpt-4o", [], ProviderSpec(protocol="openai")
            )

    def test_custom_spec_requires_supported_protocol(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                "gpt-4o",
                [],
                ProviderSpec(protocol="cohere", base_url="http://127.0.0.1:11434"),
            )

    def test_custom_spec_rejects_disallowed_domain(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                "gpt-4o",
                [],
                ProviderSpec(protocol="openai", base_url="https://evil.example.com/v1"),
            )

    def test_custom_spec_rejects_domain_suffix_attack(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                "gpt-4o",
                [],
                ProviderSpec(
                    protocol="openai",
                    base_url="https://api.openai.com.evil.example/v1",
                ),
            )

    def test_custom_spec_rejects_reserved_headers(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                "gpt-4o",
                [],
                ProviderSpec(
                    protocol="openai",
                    base_url="http://127.0.0.1:11434",
                    extra_headers={"Host": "evil.example.com"},
                ),
            )

    def test_custom_spec_rejects_header_injection(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                "gpt-4o",
                [],
                ProviderSpec(
                    protocol="openai",
                    base_url="http://127.0.0.1:11434",
                    extra_headers={"X-Test": "ok\r\nX-Evil: 1"},
                ),
            )

    def test_custom_spec_rejects_duplicate_headers(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                "gpt-4o",
                [],
                ProviderSpec(
                    protocol="openai",
                    base_url="http://127.0.0.1:11434",
                    extra_headers={"X-Test": "a", "x-test": "b"},
                ),
            )

    def test_custom_spec_rejects_missing_model(self):
        with pytest.raises(InvalidProviderSpec):
            ProviderGateway().stream_chat(
                "sk-test",
                None,
                [],
                ProviderSpec(protocol="openai", base_url="http://127.0.0.1:11434"),
            )

    def test_custom_spec_requires_api_key(self):
        with pytest.raises(ProviderNotDetected):
            ProviderGateway().stream_chat(
                "",
                "gpt-4o",
                [],
                ProviderSpec(protocol="openai", base_url="http://127.0.0.1:11434"),
            )


class TestEmbeddings:
    @pytest.mark.asyncio
    async def test_openai_embedding_uses_custom_endpoint(self):
        seen = {}

        def handler(request):
            seen["url"] = str(request.url)
            seen["auth"] = request.headers["Authorization"]
            seen["body"] = json.loads(request.content)
            return httpx.Response(200, json={"data": [{"embedding": [0.1]}]})

        spec = ProviderSpec(
            protocol="openai",
            base_url="https://api.openai.com/v1",
            model="text-embedding-3-small",
        )
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            result = await ProviderGateway(client).embed(
                "sk-test", "text-embedding-3-small", "hello", spec
            )

        assert result["data"][0]["embedding"] == [0.1]
        assert seen["url"] == "https://api.openai.com/v1/embeddings"
        assert seen["auth"] == "Bearer sk-test"
        assert seen["body"] == {"model": "text-embedding-3-small", "input": "hello"}

    @pytest.mark.asyncio
    async def test_embeddings_reject_non_openai_protocol(self):
        spec = ProviderSpec(
            protocol="anthropic",
            base_url="https://api.anthropic.com/v1",
            model="claude-sonnet-4",
        )
        with pytest.raises(InvalidProviderSpec):
            await ProviderGateway().embed("sk-ant-test", "claude-sonnet-4", "hi", spec)


def test_catalog_invariants_hold():
    """The only test that deliberately knows the private catalog."""
    entries = provider_catalog.entries()
    assert entries
    for entry in entries:
        descriptor = entry.descriptor
        assert provider_catalog.get_entry(descriptor.id) is entry
        assert entry.api_key_env.endswith("_API_KEY")
        assert entry.fallback_models
        assert all(
            model.get("provider") == descriptor.id for model in entry.fallback_models
        )
        assert descriptor.key_pattern


def test_config_keeps_embedding_default():
    assert AppConfig().models.embedding == "text-embedding-3-small"
