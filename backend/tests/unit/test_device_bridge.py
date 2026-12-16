import asyncio

import pytest

from app.device_bridge import AndroidBridgeManager


class FakeWebSocket:
    def __init__(self):
        self.messages = []

    async def send_json(self, message):
        self.messages.append(message)


@pytest.mark.asyncio
async def test_bridge_rejects_when_not_configured():
    manager = AndroidBridgeManager()
    result = await manager.execute("open_app", {"package": "com.example"})
    assert result["success"] is False
    assert result["status"] == "disabled"


@pytest.mark.asyncio
async def test_bridge_correlates_action_result():
    manager = AndroidBridgeManager("secret")
    socket = FakeWebSocket()
    await manager.register("phone-1", socket)

    task = asyncio.create_task(manager.execute("press_home", {}))
    while not socket.messages:
        await asyncio.sleep(0)
    request_id = socket.messages[0]["request_id"]

    handled = await manager.handle_result(
        "phone-1",
        {"type": "result", "request_id": request_id, "result": {"success": True, "verified": True}},
    )
    assert handled is True
    assert await task == {"success": True, "verified": True}


@pytest.mark.asyncio
async def test_bridge_cancels_pending_action_on_disconnect():
    manager = AndroidBridgeManager("secret")
    socket = FakeWebSocket()
    await manager.register("phone-1", socket)
    task = asyncio.create_task(manager.execute("press_home", {}))
    while not socket.messages:
        await asyncio.sleep(0)

    await manager.unregister("phone-1", socket)
    result = await task
    assert result["success"] is False
    assert result["status"] == "disconnected"
