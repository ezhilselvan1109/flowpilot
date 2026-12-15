import asyncio
import contextlib
import io
import json
import unittest

from flowpilot_sdk_bridge.worker import BridgeWorker


class BridgeWorkerTest(unittest.IsolatedAsyncioTestCase):
    def _parse_ndjson(self, output: str) -> list[dict]:
        return [json.loads(line) for line in output.splitlines() if line.strip()]

    async def test_mock_turn_emits_deltas_and_completed_usage(self) -> None:
        worker = BridgeWorker(mock_mode=True)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            await worker.handle_line(
                json.dumps(
                    {
                        "type": "start_turn",
                        "requestId": "req-1",
                        "prompt": "Build dashboard test",
                        "conversationId": "conv-abc",
                    }
                )
            )
            await asyncio.gather(*worker._active_tasks.values())

        frames = self._parse_ndjson(buf.getvalue())
        self.assertEqual([f["type"] for f in frames], ["delta", "delta", "delta", "completed"])
        self.assertEqual([f["kind"] for f in frames[:3]], ["thought", "tool", "text"])
        self.assertEqual(frames[1]["toolName"], "mock_tool")
        self.assertEqual(frames[2]["payload"], "ECHO:Build dashboard test")

        completed = frames[3]
        self.assertEqual(completed["requestId"], "req-1")
        self.assertEqual(completed["conversationId"], "conv-abc")
        self.assertEqual(completed["response"], "ECHO:Build dashboard test")
        self.assertEqual(completed["usage"]["thoughtsTokens"], 4)
        self.assertGreaterEqual(completed["usage"]["totalTokens"], 2)
        self.assertEqual(worker._active_tasks, {})

    async def test_cancel_interrupts_sleeping_mock_turn(self) -> None:
        worker = BridgeWorker(mock_mode=True)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            await worker.handle_line(
                json.dumps(
                    {
                        "type": "start_turn",
                        "requestId": "req-cancel",
                        "prompt": "__SLEEP__ simulate work",
                    }
                )
            )
            await asyncio.sleep(0.05)
            await worker.handle_line(json.dumps({"type": "cancel", "requestId": "req-cancel"}))
            if worker._active_tasks:
                await asyncio.gather(*worker._active_tasks.values(), return_exceptions=True)

        frames = self._parse_ndjson(buf.getvalue())
        self.assertTrue(any(f.get("type") == "delta" and f.get("kind") == "thought" for f in frames))
        errors = [f for f in frames if f.get("type") == "error"]
        self.assertEqual(len(errors), 1)
        self.assertEqual(errors[0]["requestId"], "req-cancel")
        self.assertEqual(errors[0]["code"], "CANCELLED")
        self.assertFalse(errors[0]["retryable"])
        self.assertEqual(worker._active_tasks, {})

    async def test_rejects_malformed_json_missing_request_id_and_unknown_type(self) -> None:
        worker = BridgeWorker(mock_mode=True)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            await worker.handle_line("   \n")
            await worker.handle_line("{not-json")
            await worker.handle_line(json.dumps({"type": "start_turn", "prompt": "hello"}))
            await worker.handle_line(json.dumps({"type": "unsupported", "requestId": "req-u"}))

        frames = self._parse_ndjson(buf.getvalue())
        self.assertEqual(
            [(f["code"], f["requestId"], f["retryable"]) for f in frames],
            [
                ("INVALID_JSON", "", False),
                ("MISSING_REQUEST_ID", "", False),
                ("UNKNOWN_MESSAGE_TYPE", "req-u", False),
            ],
        )


if __name__ == "__main__":
    unittest.main()
