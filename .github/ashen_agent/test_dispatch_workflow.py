#!/usr/bin/env python3
"""Regression tests for the Android-triggered GitHub Actions dispatch wiring."""
from pathlib import Path
import unittest


WORKFLOW = (Path(__file__).resolve().parents[1] / "workflows" /
            "ashen-agent-dispatch.yml").read_text(encoding="utf-8")


class DispatchProviderWiringTests(unittest.TestCase):
    def test_dispatch_passes_both_provider_secrets(self):
        self.assertIn("GROQ_API_KEY: ${{ secrets.GROQ_API_KEY }}", WORKFLOW)
        self.assertIn("OPENROUTER_API_KEY: ${{ secrets.OPENROUTER_API_KEY }}", WORKFLOW)

    def test_dispatch_configures_distinct_developer_and_reviewer_orders(self):
        self.assertIn("ASHEN_DEVELOPER_PROVIDER_ORDER: groq,openrouter", WORKFLOW)
        self.assertIn("ASHEN_REVIEWER_PROVIDER_ORDER: openrouter,groq", WORKFLOW)

    def test_dispatch_reports_secret_presence_without_printing_values(self):
        self.assertIn('print(name + ": " + ("configured" if os.environ.get(name, "").strip() else "missing"))', WORKFLOW)
        self.assertIn("No LLM provider key is available to this GitHub Actions run.", WORKFLOW)

    def test_dispatch_loads_dual_provider_coordinator(self):
        self.assertIn("Load versioned dual-provider agent implementation", WORKFLOW)
        self.assertIn("grep -q 'GROQ_API_KEY'", WORKFLOW)
        self.assertIn("grep -q 'OPENROUTER_API_KEY'", WORKFLOW)


if __name__ == "__main__":
    unittest.main()
