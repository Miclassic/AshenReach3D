#!/usr/bin/env python3
"""Offline tests for the autonomous planner response boundary."""
import unittest

import autonomous


class PlannerResponseTests(unittest.TestCase):
    def test_diagnostic_goal_recognizes_russian_diagnostic_request(self):
        self.assertTrue(autonomous.is_diagnostic_goal("Проведи диагностику ASHEN ENGINE"))

    def test_diagnostic_goal_recognizes_code_audit(self):
        self.assertTrue(autonomous.is_diagnostic_goal("Audit the code and check the engine"))

    def test_diagnostic_goal_does_not_capture_regular_build_task(self):
        self.assertFalse(autonomous.is_diagnostic_goal("Add a keyboard model unit test"))

    def test_negated_diagnostic_mode_stays_in_engineering_mode(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Переключись в режим автономной разработки, не в режим диагностики"))

    def test_negated_diagnostic_instruction_stays_in_engineering_mode(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Не запускай диагностику, найди и исправь причину падения sendRequest"))

    def test_english_negated_diagnostics_stays_in_engineering_mode(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Switch to autonomous development, not in diagnostic mode"))

    def test_explicit_fix_request_is_not_diagnostics(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Проверь код и исправь подтверждённую ошибку"))

    def test_affirmative_diagnostics_still_selects_diagnostic_mode(self):
        self.assertTrue(autonomous.is_diagnostic_goal(
            "Проведи полную диагностику ASHEN ENGINE"))

    def test_exact_done(self):
        self.assertIsNone(autonomous.parse_planner_response("DONE"))

    def test_done_with_markdown_fence(self):
        self.assertIsNone(autonomous.parse_planner_response("```text\nDONE.\n```"))

    def test_task_colon(self):
        task = "Fix null handling in the scene object selection path."
        self.assertEqual(autonomous.parse_planner_response("TASK: " + task), task)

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

    def test_rejects_overlong_task(self):
        with self.assertRaises(ValueError):
            autonomous.parse_planner_response("TASK: " + ("x" * 901))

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
