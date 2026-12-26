#!/usr/bin/env python3
"""Offline tests for the autonomous planner response boundary."""
import unittest

import autonomous


class PlannerResponseTests(unittest.TestCase):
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

    def test_preview_redacts_credentials(self):
        preview = autonomous.safe_planner_preview(
            "token=ghp_abcdefghijklmnopqrstuvwxyz123456 password=hunter2")
        self.assertNotIn("ghp_abcdefghijklmnopqrstuvwxyz123456", preview)
        self.assertNotIn("hunter2", preview)
        self.assertIn("[REDACTED]", preview)


if __name__ == "__main__":
    unittest.main()
