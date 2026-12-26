#!/usr/bin/env python3
"""Offline tests for OpenRouter provider selection and quota-safe behavior."""
import io
import json
import os
import unittest
from unittest.mock import patch
import urllib.error

import openrouter_client


class OpenRouterClientTests(unittest.TestCase):
    def setUp(self):
        self.env = patch.dict(os.environ, {
            "OPENROUTER_API_KEY": "test-key",
            "ASHEN_AGENT_MODEL": "recursive/flint-v1.1:free",
            "ASHEN_AGENT_FALLBACK_MODEL": "particle-ai/particle-1:free",
        }, clear=False)
        self.env.start()

    def tearDown(self):
        self.env.stop()

    def test_primary_request_uses_openrouter_and_free_model(self):
        body = {"choices": [{"message": {"content": "diff --git a/a b/a"}}]}
        response = io.BytesIO(json.dumps(body).encode())
        with patch.object(openrouter_client.urllib.request, "urlopen", return_value=response) as call:
            result = openrouter_client.chat_completion(
                [{"role": "user", "content": "test"}], 128, 0.1, "unit-test"
            )
        self.assertEqual(openrouter_client.response_text(result), "diff --git a/a b/a")
        request = call.call_args.args[0]
        self.assertEqual(request.full_url, openrouter_client.API_URL)
        self.assertEqual(request.get_header("Authorization"), "Bearer test-key")
        self.assertEqual(json.loads(request.data)["model"], "recursive/flint-v1.1:free")

    def test_planner_uses_ordered_free_fallback_chain(self):
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": openrouter_client.DEFAULT_PLANNER_MODEL,
            "ASHEN_PLANNER_FALLBACK_MODEL": (
                "prime-intellect/intellect-4:free,particle-ai/particle-1:free,"
                "recursive/flint-v1.1:free,nvidia/nemotron-3.5-super-vl:free,openrouter/free"
            ),
        }, clear=False):
            expected = [
                "z-ai/glm-5.3:free",
                "prime-intellect/intellect-4:free",
                "particle-ai/particle-1:free",
                "recursive/flint-v1.1:free",
                "nvidia/nemotron-3.5-super-vl:free",
                "openrouter/free",
            ]
            self.assertEqual(openrouter_client._model_chain("planner"), expected)
            self.assertEqual(
                openrouter_client._model_chain("planner-retry"), expected[1:]
            )

    def test_default_planner_model_and_fallbacks_are_free_catalog_ids(self):
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "",
            "ASHEN_PLANNER_FALLBACK_MODEL": "",
        }, clear=False):
            self.assertEqual(
                openrouter_client._model_chain("planner"),
                [
                    "z-ai/glm-5.3:free",
                    "prime-intellect/intellect-4:free",
                    "particle-ai/particle-1:free",
                    "recursive/flint-v1.1:free",
                    "nvidia/nemotron-3.5-super-vl:free",
                    "openrouter/free",
                ],
            )

    def test_planner_reasoning_is_bounded_and_output_budget_is_preserved(self):
        body = {"choices": [{"message": {"content": "TASK: implement a safe focused test"}}]}
        response = io.BytesIO(json.dumps(body).encode())
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "z-ai/glm-5.3:free",
            "ASHEN_PLANNER_FALLBACK_MODEL": "prime-intellect/intellect-4:free",
        }, clear=False), patch.object(
            openrouter_client.urllib.request, "urlopen", return_value=response
        ) as call:
            openrouter_client.chat_completion([], 2048, 0.15, "planner")
        payload = json.loads(call.call_args.args[0].data)
        self.assertEqual(payload["model"], "z-ai/glm-5.3:free")
        self.assertEqual(payload["max_tokens"], 2048)
        self.assertEqual(payload["reasoning"], {"effort": "low"})

    def test_non_reasoning_planner_fallback_does_not_receive_reasoning_override(self):
        body = {"choices": [{"message": {"content": "TASK: implement a safe focused test"}}]}
        response = io.BytesIO(json.dumps(body).encode())
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "recursive/flint-v1.1:free",
            "ASHEN_PLANNER_FALLBACK_MODEL": "openrouter/free",
        }, clear=False), patch.object(
            openrouter_client.urllib.request, "urlopen", return_value=response
        ) as call:
            openrouter_client.chat_completion([], 1536, 0.15, "planner")
        payload = json.loads(call.call_args.args[0].data)
        self.assertNotIn("reasoning", payload)

    def test_missing_key_stops_before_network(self):
        with patch.dict(os.environ, {"OPENROUTER_API_KEY": ""}), \
             patch.object(openrouter_client.urllib.request, "urlopen") as call:
            with self.assertRaisesRegex(RuntimeError, "OPENROUTER_API_KEY is missing"):
                openrouter_client.chat_completion([], 64, 0.1)
        call.assert_not_called()

    def test_rate_limit_does_not_retry_or_burn_fallback_quota(self):
        error = urllib.error.HTTPError(
            openrouter_client.API_URL, 429, "rate limited",
            {"Retry-After": "60"}, io.BytesIO(b'{"error":{"message":"daily limit"}}')
        )
        with patch.object(openrouter_client.urllib.request, "urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(RuntimeError, "stopped without retry"):
                openrouter_client.chat_completion([], 64, 0.1)
        self.assertEqual(call.call_count, 1)

    def test_unavailable_primary_uses_one_free_fallback(self):
        error = urllib.error.HTTPError(
            openrouter_client.API_URL, 503, "unavailable", {},
            io.BytesIO(b'{"error":{"message":"provider unavailable"}}')
        )
        response = io.BytesIO(json.dumps(
            {"choices": [{"message": {"content": "fallback"}}]}
        ).encode())
        with patch.object(openrouter_client.urllib.request, "urlopen",
                          side_effect=[error, response]) as call:
            result = openrouter_client.chat_completion([], 64, 0.1)
        self.assertEqual(openrouter_client.response_text(result), "fallback")
        self.assertEqual(call.call_count, 2)
        second_request = call.call_args_list[1].args[0]
        self.assertEqual(json.loads(second_request.data)["model"], "particle-ai/particle-1:free")


    def test_empty_primary_response_uses_next_planner_model(self):
        empty = io.BytesIO(json.dumps({"choices": [{"message": {"content": ""}}]}).encode())
        valid = io.BytesIO(json.dumps(
            {"choices": [{"message": {"content": "TASK: implement a safe focused test"}}]}
        ).encode())
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "primary/model:free",
            "ASHEN_PLANNER_FALLBACK_MODEL": "fallback/model:free,openrouter/free",
        }, clear=False), patch.object(
            openrouter_client.urllib.request, "urlopen",
            side_effect=[empty, valid],
        ) as call:
            result = openrouter_client.chat_completion([], 64, 0.1, "planner")
        self.assertIn("TASK:", openrouter_client.response_text(result))
        self.assertEqual(call.call_count, 2)
        self.assertEqual(
            json.loads(call.call_args_list[1].args[0].data)["model"],
            "fallback/model:free",
        )

    def test_empty_responses_rotate_through_all_configured_planner_models(self):
        empty1 = io.BytesIO(b'{"choices":[{"message":{"content":""}}]}')
        empty2 = io.BytesIO(b'{"choices":[]}')
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "primary/model:free",
            "ASHEN_PLANNER_FALLBACK_MODEL": "fallback/model:free",
        }, clear=False), patch.object(
            openrouter_client.urllib.request, "urlopen",
            side_effect=[empty1, empty2],
        ) as call:
            with self.assertRaisesRegex(RuntimeError, "No planner model returned usable text"):
                openrouter_client.chat_completion([], 64, 0.1, "planner")
        self.assertEqual(call.call_count, 2)

    def test_invalid_model_error_uses_next_configured_model(self):
        error = urllib.error.HTTPError(
            openrouter_client.API_URL, 400, "invalid model", {},
            io.BytesIO(b'{"error":{"message":"is not a valid model ID"}}')
        )
        valid = io.BytesIO(json.dumps(
            {"choices": [{"message": {"content": "valid response"}}]}
        ).encode())
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "retired/model:free",
            "ASHEN_PLANNER_FALLBACK_MODEL": "known/model:free",
        }, clear=False), patch.object(
            openrouter_client.urllib.request, "urlopen",
            side_effect=[error, valid],
        ) as call:
            result = openrouter_client.chat_completion([], 64, 0.1, "planner")
        self.assertEqual(openrouter_client.response_text(result), "valid response")
        self.assertEqual(call.call_count, 2)

    def test_paid_model_is_rejected(self):
        with patch.dict(os.environ, {"ASHEN_AGENT_MODEL": "some/paid-model"}):
            with self.assertRaisesRegex(RuntimeError, "restricted to free"):
                openrouter_client.chat_completion([], 64, 0.1)


if __name__ == "__main__":
    unittest.main()
