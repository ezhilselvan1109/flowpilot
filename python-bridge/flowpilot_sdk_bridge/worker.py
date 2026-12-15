"""
Out-of-process FLOWPILOT Python SDK Bridge Worker (stdin/stdout NDJSON IPC, zero network ports).

Implements ADR-011 / TASK-063 protocol messages:
  Inbound (stdin):
    - {"type": "start_turn", "requestId": "...", "prompt": "...", "workspaceRoot": "...",
       "sandboxEnabled": true, "saveDir": "...", "conversationId": "...", "model": "..."}
    - {"type": "cancel", "requestId": "..."}
  Outbound (stdout):
    - {"type": "delta", "requestId": "...", "kind": "thought|text|tool", "payload": "...", "toolName": "..."}
    - {"type": "completed", "requestId": "...", "conversationId": "...", "response": "...",
       "usage": {"inputTokens": 0, "outputTokens": 0, "thoughtsTokens": 0, "totalTokens": 0}}
    - {"type": "error", "requestId": "...", "code": "...", "message": "...", "retryable": true}
"""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import sys
from pathlib import Path
from typing import Any


def emit(message: dict[str, Any]) -> None:
    """Write one compact NDJSON message line and flush immediately."""
    sys.stdout.write(json.dumps(message, ensure_ascii=False) + "\n")
    sys.stdout.flush()


class BridgeWorker:
    """Async NDJSON turn coordinator supporting mock echo mode and optional google-antigravity SDK."""

    def __init__(self, mock_mode: bool = False) -> None:
        self.mock_mode = mock_mode
        self._active_tasks: dict[str, asyncio.Task[None]] = {}
        self._active_responses: dict[str, Any] = {}

    async def handle_line(self, raw_line: str) -> None:
        line = raw_line.strip()
        if not line:
            return
        try:
            payload = json.loads(line)
        except json.JSONDecodeError as exc:
            emit({
                "type": "error",
                "requestId": "",
                "code": "INVALID_JSON",
                "message": f"Malformed JSON input: {exc}",
                "retryable": False,
            })
            return

        msg_type = payload.get("type")
        request_id = str(payload.get("requestId") or "")

        if msg_type == "start_turn":
            if not request_id:
                emit({
                    "type": "error",
                    "requestId": "",
                    "code": "MISSING_REQUEST_ID",
                    "message": "start_turn requires non-empty requestId",
                    "retryable": False,
                })
                return
            task = asyncio.create_task(self._run_turn(request_id, payload))
            self._active_tasks[request_id] = task
        elif msg_type == "cancel":
            await self._cancel_turn(request_id)
        else:
            emit({
                "type": "error",
                "requestId": request_id,
                "code": "UNKNOWN_MESSAGE_TYPE",
                "message": f"Unsupported IPC message type: {msg_type}",
                "retryable": False,
            })

    async def _cancel_turn(self, request_id: str) -> None:
        response = self._active_responses.get(request_id)
        if response is not None and hasattr(response, "cancel"):
            try:
                await response.cancel()
            except Exception:
                pass
        task = self._active_tasks.get(request_id)
        if task is not None and not task.done():
            task.cancel()

    async def _run_turn(self, request_id: str, payload: dict[str, Any]) -> None:
        try:
            if self.mock_mode:
                await self._run_mock_turn(request_id, payload)
            else:
                await self._run_live_sdk_turn(request_id, payload)
        except asyncio.CancelledError:
            emit({
                "type": "error",
                "requestId": request_id,
                "code": "CANCELLED",
                "message": "Turn cancelled by operator request",
                "retryable": False,
            })
        except Exception as exc:
            emit({
                "type": "error",
                "requestId": request_id,
                "code": "WORKER_EXCEPTION",
                "message": str(exc),
                "retryable": True,
            })
        finally:
            self._active_tasks.pop(request_id, None)
            self._active_responses.pop(request_id, None)

    async def _run_mock_turn(self, request_id: str, payload: dict[str, Any]) -> None:
        prompt = str(payload.get("prompt") or "")
        if "__SLEEP__" in prompt:
            emit({
                "type": "delta",
                "requestId": request_id,
                "kind": "thought",
                "payload": "Simulating long-running turn...",
            })
            await asyncio.sleep(30.0)

        if "__CRASH__" in prompt:
            sys.stderr.write("Simulated worker crash with secret sk-bridgeCrashSecret123456\n")
            sys.stderr.flush()
            os._exit(42)

        conversation_id = str(payload.get("conversationId") or f"mock-conv-{request_id}")
        emit({
            "type": "delta",
            "requestId": request_id,
            "kind": "thought",
            "payload": "Processing mock SDK turn",
        })
        emit({
            "type": "delta",
            "requestId": request_id,
            "kind": "tool",
            "toolName": "mock_tool",
            "payload": "workspace checked",
        })
        text = f"ECHO:{prompt}"
        emit({
            "type": "delta",
            "requestId": request_id,
            "kind": "text",
            "payload": text,
        })
        emit({
            "type": "completed",
            "requestId": request_id,
            "conversationId": conversation_id,
            "response": text,
            "usage": {
                "inputTokens": max(1, len(prompt) // 4),
                "outputTokens": max(1, len(text) // 4),
                "thoughtsTokens": 4,
                "totalTokens": max(1, len(prompt) // 4) + max(1, len(text) // 4),
            },
        })

    async def _run_live_sdk_turn(self, request_id: str, payload: dict[str, Any]) -> None:
        try:
            from google.antigravity import (  # type: ignore[import-not-found]
                Agent,
                AntigravityCancelledError,
                CapabilitiesConfig,
                LocalAgentConfig,
            )
        except ImportError as exc:
            emit({
                "type": "error",
                "requestId": request_id,
                "code": "SDK_NOT_INSTALLED",
                "message": f"google-antigravity SDK is not installed: {exc}",
                "retryable": False,
            })
            return

        prompt = str(payload.get("prompt") or "")
        save_dir = payload.get("saveDir")
        conversation_id = payload.get("conversationId")
        model = payload.get("model")

        config_kwargs: dict[str, Any] = {
            "capabilities": CapabilitiesConfig(),
        }
        if save_dir:
            config_kwargs["save_dir"] = str(Path(str(save_dir)))
        if conversation_id:
            config_kwargs["conversation_id"] = str(conversation_id)
        if model:
            config_kwargs["model"] = str(model)

        config = LocalAgentConfig(**config_kwargs)
        text_chunks: list[str] = []

        async with Agent(config) as agent:
            try:
                response = await agent.chat(prompt)
                self._active_responses[request_id] = response

                async def stream_thoughts() -> None:
                    if hasattr(response, "thoughts"):
                        async for thought in response.thoughts:
                            emit({
                                "type": "delta",
                                "requestId": request_id,
                                "kind": "thought",
                                "payload": str(thought),
                            })

                async def stream_tools() -> None:
                    if hasattr(response, "tool_calls"):
                        async for call in response.tool_calls:
                            emit({
                                "type": "delta",
                                "requestId": request_id,
                                "kind": "tool",
                                "toolName": getattr(call, "name", "tool"),
                                "payload": str(getattr(call, "args", "")),
                            })

                async def stream_tokens() -> None:
                    async for token in response:
                        chunk = str(token)
                        text_chunks.append(chunk)
                        emit({
                            "type": "delta",
                            "requestId": request_id,
                            "kind": "text",
                            "payload": chunk,
                        })

                await asyncio.gather(stream_thoughts(), stream_tools(), stream_tokens())

                usage_payload: dict[str, int] | None = None
                total_usage = getattr(getattr(agent, "conversation", None), "total_usage", None)
                if total_usage is not None:
                    in_tok = int(getattr(total_usage, "prompt_token_count", 0) or 0)
                    out_tok = int(getattr(total_usage, "candidates_token_count", 0) or 0)
                    think_tok = int(getattr(total_usage, "thoughts_token_count", 0) or 0)
                    tot_tok = int(getattr(total_usage, "total_token_count", in_tok + out_tok) or 0)
                    usage_payload = {
                        "inputTokens": max(0, in_tok),
                        "outputTokens": max(0, out_tok),
                        "thoughtsTokens": max(0, think_tok),
                        "totalTokens": max(0, tot_tok),
                    }

                resolved_conv = getattr(agent, "conversation_id", conversation_id) or ""
                completed_msg: dict[str, Any] = {
                    "type": "completed",
                    "requestId": request_id,
                    "conversationId": str(resolved_conv),
                    "response": "".join(text_chunks),
                }
                if usage_payload is not None:
                    completed_msg["usage"] = usage_payload
                emit(completed_msg)
            except AntigravityCancelledError:
                emit({
                    "type": "error",
                    "requestId": request_id,
                    "code": "CANCELLED",
                    "message": "Turn cancelled via AntigravityCancelledError",
                    "retryable": False,
                })


async def run_worker_loop(mock_mode: bool) -> None:
    worker = BridgeWorker(mock_mode=mock_mode)
    loop = asyncio.get_running_loop()
    while True:
        raw_line = await loop.run_in_executor(None, sys.stdin.readline)
        if raw_line == "":
            break
        await worker.handle_line(raw_line)
    if worker._active_tasks:
        await asyncio.gather(*worker._active_tasks.values(), return_exceptions=True)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="FLOWPILOT Python SDK Bridge NDJSON Worker")
    parser.add_argument(
        "--mock",
        action="store_true",
        help="Run deterministic echo/cancellation mock worker without calling live AI APIs.",
    )
    args = parser.parse_args(argv)
    asyncio.run(run_worker_loop(mock_mode=args.mock))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
