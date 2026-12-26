#!/usr/bin/env python3
"""Offline tests for dual-provider routing and bounded failover."""
import io
import json
import os
import unittest
from unittest.mock import patch
import urllib.error

import openrouter_client as client


def response(content="ok", model="test-model"):
    stream = io.BytesIO(json.dumps({
        "model": model,
        "choices": [{"message": {"content": content}, "finish_reason": "stop"}],
    }).encode())
    stream.headers = {}
    return stream


def http_error(status, body='{"error":{"message":"provider unavailable"}}'):
    return urllib.error.HTTPError(
        "https://example.invalid", status, "provider error", {},
        io.BytesIO(body.encode())
    )


class DualProviderTests(unittest.TestCase):
    def setUp(self):
        client._PROVIDER_STATE.clear()
        self.env = patch.dict(os.environ, {
            "GROQ_API_KEY": "groq-test-key",
            "OPENROUTER_API_KEY": "openrouter-test-key",
            "ASHEN_DEVELOPER_PROVIDER_ORDER": "groq,openrouter",
            "ASHEN_REVIEWER_PROVIDER_ORDER": "openrouter,groq",
            "ASHEN_GROQ_DEVELOPER_MODEL": "openai/gpt-oss-20b",
            "ASHEN_OPENROUTER_DEVELOPER_MODEL": "google/gemma-4-26b-a4b-it:free",
        }, clear=False)
        self.env.start()

    def tearDown(self):
        self.env.stop()

    def test_developer_prefers_groq(self):
        with patch.object(client.urllib.request, "urlopen", return_value=response()) as call:
            result = client.chat_completion([], 64, 0.1, "code-repair")
        request = call.call_args.args[0]
        self.assertEqual(request.full_url, client.PROVIDERS["groq"]["url"])
        self.assertEqual(request.get_header("Authorization"), "Bearer groq-test-key")
        self.assertEqual(json.loads(request.data)["model"], "openai/gpt-oss-20b")
        self.assertEqual(json.loads(request.data)["max_completion_tokens"], 64)
        self.assertNotIn("max_tokens", json.loads(request.data))
        self.assertEqual(result["_ashen_provider"], "groq")

    def test_reviewer_prefers_openrouter(self):
        with patch.object(client.urllib.request, "urlopen", return_value=response()) as call:
            result = client.chat_completion([], 64, 0.1, "reviewer")
        request = call.call_args.args[0]
        self.assertEqual(request.full_url, client.PROVIDERS["openrouter"]["url"])
        self.assertEqual(request.get_header("Authorization"), "Bearer openrouter-test-key")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(json.loads(request.data)["model"], "google/gemma-4-31b-it:free")

    def test_groq_rate_limit_fails_over_to_openrouter_once(self):
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(429), response("fallback")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

    def test_openrouter_quota_error_fails_over_to_groq(self):
        body = '{"error":{"message":"daily free quota","metadata":{"limit_source":"free_model_daily_requests"}}}'
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(429, body), response("groq fallback")]) as call:
            result = client.chat_completion([], 64, 0.1, "reviewer")
        self.assertEqual(result["_ashen_provider"], "groq")
        self.assertEqual(call.call_count, 2)

    def test_provider_is_never_called_twice_in_one_completion(self):
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(429), http_error(429)]) as call:
            with self.assertRaisesRegex(RuntimeError, "All configured LLM providers failed"):
                client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(call.call_count, 2)

    def test_single_provider_retries_once_after_transient_5xx(self):
        with patch.dict(os.environ, {"GROQ_API_KEY": "", "OPENROUTER_API_KEY": "or-key",
                                     "ASHEN_DEVELOPER_PROVIDER_ORDER": "openrouter"}), \\
             patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(503), response("recovered")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

    def test_only_configured_provider_is_used(self):
        with patch.dict(os.environ, {"GROQ_API_KEY": "", "OPENROUTER_API_KEY": "or-key"}), \
             patch.object(client.urllib.request, "urlopen", return_value=response()) as call:
            client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(call.call_args.args[0].full_url, client.PROVIDERS["openrouter"]["url"])

    def test_missing_both_keys_stops_before_network(self):
        with patch.dict(os.environ, {"GROQ_API_KEY": "", "OPENROUTER_API_KEY": ""}), \
             patch.object(client.urllib.request, "urlopen") as call:
            with self.assertRaisesRegex(RuntimeError, "No provider API key"):
                client.chat_completion([], 64, 0.1)
        call.assert_not_called()

    def test_empty_primary_response_uses_other_provider(self):
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[response(""), response("usable")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

    def test_provider_orders_are_independently_configurable(self):
        with patch.dict(os.environ, {
            "ASHEN_DEVELOPER_PROVIDER_ORDER": "openrouter,groq",
            "ASHEN_REVIEWER_PROVIDER_ORDER": "groq,openrouter",
        }):
            self.assertEqual(client._provider_chain("developer"), ["openrouter", "groq"])
            self.assertEqual(client._provider_chain("reviewer"), ["groq", "openrouter"])

    def test_model_overrides_are_role_specific(self):
        with patch.dict(os.environ, {"ASHEN_GROQ_REVIEWER_MODEL": "openai/gpt-oss-120b"}):
            self.assertEqual(client._model("groq", "reviewer"), "openai/gpt-oss-120b")
            self.assertEqual(client._model("groq", "developer"), "openai/gpt-oss-20b")

    def test_response_text_handles_openai_compatible_content(self):
        self.assertEqual(client.response_text({"choices":[{"message":{"content":"  hi  "}}]}), "hi")
        self.assertEqual(client.response_text({"choices":[]}), "")



    def test_estimator_accounts_for_prompt_and_completion_budget(self):
        estimate = client.estimate_tokens([{"role": "user", "content": "x" * 300}])
        self.assertGreaterEqual(estimate, 150)
        self.assertLessEqual(estimate, 170)

    def test_reported_remaining_tokens_route_to_provider_with_more_headroom(self):
        client._PROVIDER_STATE.clear()
        client._record_headers("groq", {"x-ratelimit-remaining-tokens": "500"}, 200)
        client._record_headers("openrouter", {"x-ratelimit-remaining-tokens": "9000"}, 200)
        ordered, skipped = client._ordered_candidates(["groq", "openrouter"], 1000)
        self.assertEqual(ordered, ["openrouter"])
        self.assertEqual(skipped, ["groq(insufficient-reported-token-budget)"])

    def test_retry_after_sets_provider_cooldown(self):
        client._PROVIDER_STATE.clear()
        state = client._record_headers("groq", {"retry-after": "45"}, 429)
        self.assertGreater(state["cooldown_until"], __import__("time").time() + 40)

    def test_non_retryable_oversize_is_not_replayed_to_second_provider(self):
        client._PROVIDER_STATE.clear()
        error = http_error(413, '{"error":{"message":"payload too large"}}')
        error.headers = {"X-Should-Retry": "false"}
        with patch.object(client.urllib.request, "urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(RuntimeError, "no unchanged replay"):
                client.chat_completion([{"role": "user", "content": "large"}], 64, 0.1)
        self.assertEqual(call.call_count, 1)

    def test_finish_reason_length_is_not_accepted_as_success(self):
        truncated = io.BytesIO(json.dumps({
            "choices": [{"message": {"content": "partial"}, "finish_reason": "length"}]
        }).encode())
        truncated.headers = {}
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[truncated, response("complete")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

if __name__ == "__main__":
    unittest.main()
