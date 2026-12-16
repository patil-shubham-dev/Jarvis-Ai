"""Authenticated backend-to-Android action bridge."""

import asyncio
import logging
import secrets
from dataclasses import dataclass, field
from typing import Any

from fastapi import WebSocket

logger = logging.getLogger(__name__)


@dataclass
class ConnectedDevice:
    device_id: str
    websocket: WebSocket
    pending: dict[str, asyncio.Future] = field(default_factory=dict)


class AndroidBridgeManager:
    def __init__(self, token: str = ""):
        self.token = token
        self._devices: dict[str, ConnectedDevice] = {}
        self._lock = asyncio.Lock()

    @property
    def enabled(self) -> bool:
        return bool(self.token)

    @property
    def device_count(self) -> int:
        return len(self._devices)

    def authenticate(self, supplied_token: str) -> bool:
        return bool(self.token) and secrets.compare_digest(self.token, supplied_token or "")

    async def register(self, device_id: str, websocket: WebSocket) -> None:
        async with self._lock:
            previous = self._devices.get(device_id)
            if previous:
                await self._cancel_pending(previous, "Device reconnected")
            self._devices[device_id] = ConnectedDevice(device_id, websocket)

    async def unregister(self, device_id: str, websocket: WebSocket) -> None:
        async with self._lock:
            current = self._devices.get(device_id)
            if current and current.websocket is websocket:
                await self._cancel_pending(current, "Device disconnected")
                self._devices.pop(device_id, None)

    async def handle_result(self, device_id: str, message: dict[str, Any]) -> bool:
        device = self._devices.get(device_id)
        if not device:
            return False
        request_id = str(message.get("request_id", ""))
        future = device.pending.pop(request_id, None)
        if not future or future.done():
            return False
        future.set_result(message.get("result", {"success": False, "error": "Malformed bridge result"}))
        return True

    async def execute(self, action: str, params: dict[str, Any], timeout: float = 30.0) -> dict[str, Any]:
        if not self.enabled:
            return {"success": False, "status": "disabled", "error": "Android bridge is not configured"}
        if not self._devices:
            return {"success": False, "status": "unavailable", "error": "No Android device is connected"}

        device = next(iter(self._devices.values()))
        request_id = secrets.token_urlsafe(16)
        loop = asyncio.get_running_loop()
        future = loop.create_future()
        device.pending[request_id] = future
        try:
            await device.websocket.send_json({
                "type": "action",
                "request_id": request_id,
                "action": action,
                "params": params,
            })
            result = await asyncio.wait_for(future, timeout=timeout)
            if isinstance(result, dict):
                return result
            return {"success": False, "status": "invalid_result", "error": "Android returned an invalid result"}
        except TimeoutError:
            return {"success": False, "status": "timeout", "error": "Android did not respond before the bridge timeout"}
        except Exception as exc:  # noqa: BLE001 - report transport failure as a bridge result
            logger.warning("Android bridge action failed: %s", exc)
            return {"success": False, "status": "transport_error", "error": str(exc)}
        finally:
            device.pending.pop(request_id, None)

    async def _cancel_pending(self, device: ConnectedDevice, reason: str) -> None:
        for future in device.pending.values():
            if not future.done():
                future.set_result({"success": False, "status": "disconnected", "error": reason})
        device.pending.clear()


bridge_manager = AndroidBridgeManager()
