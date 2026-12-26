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

    def test_planner_uses_dedicated_free_model_chain(self):
        with patch.dict(os.environ, {
            "ASHEN_PLANNER_MODEL": "nvidia/nemotron-3-ultra:free",
            "ASHEN_PLANNER_FALLBACK_MODEL": "openrouter/free",
        }, clear=False):
            self.assertEqual(
                openrouter_client._model_chain("planner"),
                ["nvidia/nemotron-3-ultra:free", "openrouter/free"],
            )
            self.assertEqual(
                openrouter_client._model_chain("planner-retry"),
                ["openrouter/free"],
            )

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

    def test_paid_model_is_rejected(self):
        with patch.dict(os.environ, {"ASHEN_AGENT_MODEL": "some/paid-model"}):
            with self.assertRaisesRegex(RuntimeError, "restricted to free"):
                openrouter_client.chat_completion([], 64, 0.1)


if __name__ == "__main__":
    unittest.main()
