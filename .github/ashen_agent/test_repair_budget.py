#!/usr/bin/env python3
"""Offline tests for Groq request-budget safeguards."""
import unittest

import repair


class RequestBudgetTests(unittest.TestCase):
    def test_estimator_counts_serialized_messages_conservatively(self):
        messages = [{"role": "user", "content": "x" * 300}]
        self.assertEqual(repair.estimate_prompt_tokens(messages), 110)

    def test_request_budget_accepts_safe_prompt(self):
        messages = [{"role": "user", "content": "small focused task"}]
        self.assertGreater(repair.validate_request_budget(messages), 0)

    def test_request_budget_rejects_oversized_prompt_before_network_call(self):
        messages = [{"role": "user", "content": "x" * 18000}]
        with self.assertRaisesRegex(RuntimeError, "No API request was sent"):
            repair.validate_request_budget(messages)

    def test_completion_budget_is_bounded(self):
        self.assertEqual(repair.MAX_COMPLETION_TOKENS, 1024)
        self.assertEqual(repair.MAX_PROMPT_TOKENS + repair.MAX_COMPLETION_TOKENS, 6624)


if __name__ == "__main__":
    unittest.main()
