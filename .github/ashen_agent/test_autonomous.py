#!/usr/bin/env python3
"""Offline tests for deterministic task selection and diagnostic routing."""
import unittest
from unittest.mock import patch
import autonomous


class DeterministicPlannerTests(unittest.TestCase):
    def test_task_limit_reads_and_clamps_requested_range(self):
        self.assertEqual(autonomous.task_limit("2"), 2)
        self.assertEqual(autonomous.task_limit("9"), 4)
        self.assertEqual(autonomous.task_limit("0"), 1)
        self.assertEqual(autonomous.task_limit("invalid"), 1)

    def test_secret_redaction_covers_provider_and_github_tokens(self):
        sample = "Bearer abc.def gsk_123456789012345 sk-or-v1-abcdef0123456789 sk-or-v1_abcdefghijk github_pat_abcdefghijk ghp_abcdefghijk"
        redacted = autonomous.redact_secrets(sample)
        for token in ("abc.def", "gsk_123456789012345", "sk-or-v1-abcdef0123456789", "sk-or-v1_abcdefghijk",
                      "github_pat_abcdefghijk", "ghp_abcdefghijk"):
            self.assertNotIn(token, redacted)

    def test_reviewer_refuses_patch_larger_than_full_review_budget(self):
        with patch.object(autonomous, "ask", side_effect=AssertionError("oversized diff must not be sent")):
            verdict = autonomous.review("task", "x" * 13501, "build passed", "tests passed")
        self.assertTrue(verdict.startswith("FIX:"))


    def test_explicit_user_goal_is_used_without_any_llm_call(self):
        goal = "Improve null handling in the scene object selection path with a regression test."
        with patch.object(autonomous, "ask", side_effect=AssertionError("planner must not call an LLM")):
            self.assertEqual(autonomous.plan(goal, "no markers", [], []), goal)

    def test_generic_goal_selects_a_real_todo_marker(self):
        state = ("--- app/src/main/java/com/ashen/ai/EngineStudioActivity.kt:42 (TODO) ---\n"
                 "42: // TODO: validate selection bounds")
        task = autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            state, [], []
        )
        self.assertIn("EngineStudioActivity.kt:42", task)
        self.assertIn("TODO", task)

    def test_generic_goal_returns_none_when_no_actionable_marker_exists(self):
        self.assertIsNone(autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            "No TODO/FIXME markers found.", [], []
        ))

    def test_generic_goal_prioritizes_confirmed_baseline_test_failure(self):
        state = "BASELINE_UNIT_TEST_FAILURE:\napp/src/test/java/com/ashen/ai/SceneTest.kt: assertion failed"
        task = autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            state, [], []
        )
        self.assertIn("baseline Android unit-test failure", task)
        self.assertIn("SceneTest.kt", task)

    def test_generic_goal_prioritizes_confirmed_baseline_build_failure(self):
        state = "BASELINE_BUILD_FAILURE:\napp/src/main/cpp/native_engine.cpp: compiler error"
        task = autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            state, [], []
        )
        self.assertIn("baseline Android build failure", task)
        self.assertIn("native_engine.cpp", task)

    def test_diagnostic_goal_recognizes_russian_diagnostic_request(self):
        self.assertTrue(autonomous.is_diagnostic_goal("Проведи диагностику ASHEN ENGINE"))

    def test_diagnostic_goal_recognizes_code_audit(self):
        self.assertTrue(autonomous.is_diagnostic_goal("Audit the code and check the engine"))

    def test_diagnostic_goal_respects_russian_negation(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Переключись в режим автономной разработки, не в режим диагностики"))

    def test_diagnostic_goal_respects_russian_negated_command(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Не запускай диагностику, найди и исправь причину падения sendRequest"))

    def test_diagnostic_goal_respects_english_negation(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Switch to autonomous development, not in diagnostic mode"))

    def test_diagnostic_goal_prefers_explicit_engineering_action(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Проверь код и исправь подтверждённую ошибку"))

    def test_diagnostic_goal_does_not_capture_regular_build_task(self):
        self.assertFalse(autonomous.is_diagnostic_goal("Add a keyboard model unit test"))

    def test_noop_response_detection_remains_safe(self):
        self.assertTrue(autonomous.is_noop_response("No changes needed; already implemented"))
        self.assertFalse(autonomous.is_noop_response("Groq API HTTP 429: rate limit exceeded"))

    def test_preview_redacts_credentials(self):
        preview = autonomous.safe_planner_preview(
            "token=ghp_abcdefghijklmnopqrstuvwxyz123456 password=hunter2")
        self.assertNotIn("ghp_abcdefghijklmnopqrstuvwxyz123456", preview)
        self.assertNotIn("hunter2", preview)
        self.assertIn("[REDACTED]", preview)


if __name__ == "__main__":
    unittest.main()
