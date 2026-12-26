#!/usr/bin/env python3
"""Offline tests for the autonomous planner response boundary."""
import unittest

import autonomous


class PlannerResponseTests(unittest.TestCase):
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

    def test_planner_policy_allows_requested_features_without_todo_markers(self):
        policy = autonomous.planner_system_prompt()
        self.assertIn("NOT prerequisites", policy)
        self.assertIn("user's explicit engineering goal", policy)
        self.assertIn("Existing functions are expected extension points", policy)
        self.assertIn("under 700 characters", policy)

    def test_planner_accepts_feature_task_without_defect_evidence(self):
        from unittest.mock import patch
        task = ("Extend setObjectColor in "
                "app/src/main/java/com/ashen/ai/EngineStudioActivity.kt "
                "to apply a material color to the selected model component.")
        with patch.object(autonomous, "ask", return_value="TASK: " + task):
            result = autonomous.plan(
                "Добавить поддержку задания цвета отдельным компонентам модели",
                "No TODO/FIXME markers found. Existing color/material code is present.",
                [], [])
        self.assertEqual(result, task)

    def test_planner_retries_with_separate_model_after_tool_markup(self):
        from unittest.mock import patch
        task = ("Extend the selected-object color handler in "
                "app/src/main/java/com/ashen/ai/EngineStudioActivity.kt "
                "with safe component color validation.")
        with patch.object(autonomous, "ask",
                          side_effect=["I'll inspect the repo <tool_call>shell</tool_call>",
                                       "TASK: " + task]) as mocked:
            result = autonomous.plan("Improve component color editing", "Source evidence", [], [])
        self.assertEqual(result, task)
        self.assertEqual(mocked.call_count, 2)
        self.assertEqual(mocked.call_args.kwargs["purpose"], "planner-retry")

    def test_exact_done(self):
        self.assertIsNone(autonomous.parse_planner_response("DONE"))

    def test_done_with_markdown_fence(self):
        self.assertIsNone(autonomous.parse_planner_response("```text\nDONE.\n```"))

    def test_task_colon(self):
        task = "Fix null handling in the scene object selection path."
        self.assertEqual(autonomous.parse_planner_response("TASK: " + task), task.rstrip())

    def test_lowercase_markdown_bullet(self):
        task = "Add bounds validation before updating the selected scene object."
        self.assertEqual(autonomous.parse_planner_response("- task: " + task), task)

    def test_task_on_following_line(self):
        task = "Add a guard for invalid Vulkan handles before resource destruction."
        self.assertEqual(autonomous.parse_planner_response("TASK:\n" + task), task)

    def test_json_task(self):
        task = "Cover the camera zoom clamp with a focused unit test."
        answer = '{"action":"TASK","task":"' + task + '"}'
        self.assertEqual(autonomous.parse_planner_response(answer), task)

    def test_json_done(self):
        self.assertIsNone(autonomous.parse_planner_response('{"action":"DONE"}'))

    def test_rejects_unlabelled_text(self):
        with self.assertRaises(ValueError):
            autonomous.parse_planner_response("I will inspect the project and make a change.")

    def test_rejects_short_task(self):
        with self.assertRaises(ValueError):
            autonomous.parse_planner_response("TASK: Fix it.")

    def test_accepts_detailed_feature_task_over_previous_1800_char_limit(self):
        task = ("File: app/src/main/java/com/ashen/ai/MeshData.kt. Extend MeshData "
                "with setComponentColor(componentId, r, g, b, a), persist independent "
                "RGBA values by stable component id, validate finite normalized color "
                "channels, preserve the existing mesh/material API, and add focused "
                "unit tests for defaults, updates, invalid ids and serialization. " +
                ("implementation detail " * 105))
        self.assertGreater(len(task), 1800)
        self.assertLessEqual(len(task), autonomous.MAX_PLANNER_TASK_CHARS)
        self.assertEqual(autonomous.parse_planner_response("**TASK:** " + task), task.rstrip())

    def test_rejects_task_above_explicit_hard_limit(self):
        with self.assertRaisesRegex(ValueError, "safe length bounds"):
            autonomous.parse_planner_response(
                "TASK: " + ("x" * (autonomous.MAX_PLANNER_TASK_CHARS + 1)))

    def test_noop_response_detects_existing_implementation(self):
        self.assertTrue(autonomous.is_noop_response(
            "Groq returned no unified diff: No changes needed; function already implements the required behavior."))

    def test_noop_response_does_not_match_real_patch_failure(self):
        self.assertFalse(autonomous.is_noop_response(
            "Groq API HTTP 429: rate limit exceeded"))

    def test_noop_response_detects_empty_source_diff(self):
        self.assertTrue(autonomous.is_noop_response("NO_SOURCE_DIFF: stopping without recording success."))

    def test_preview_redacts_credentials(self):
        preview = autonomous.safe_planner_preview(
            "token=ghp_abcdefghijklmnopqrstuvwxyz123456 password=hunter2")
        self.assertNotIn("ghp_abcdefghijklmnopqrstuvwxyz123456", preview)
        self.assertNotIn("hunter2", preview)
        self.assertIn("[REDACTED]", preview)


if __name__ == "__main__":
    unittest.main()
