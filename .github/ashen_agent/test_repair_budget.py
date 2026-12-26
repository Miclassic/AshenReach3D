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
        with self.assertRaisesRegex(RuntimeError, "no API request was sent"):
            repair.validate_request_budget(messages)


    def test_explicit_source_path_excludes_unrelated_ranked_files(self):
        target = "app/src/main/java/com/ashen/ai/ReferenceResearch.kt"
        unrelated = "app/src/main/shaders/triangle.frag"
        task = ("Implement the formatReferences(refs: List<Reference>) function "
                "in " + target + " to format reference entries.")
        self.assertEqual(repair.resolve_requested_targets([target, unrelated], task), [target])

    def test_explicit_function_context_contains_only_target_function(self):
        target = "app/src/main/java/com/ashen/ai/ReferenceResearch.kt"
        source = """package com.ashen.ai
import java.net.URL
object ReferenceResearch {
    data class Reference(val title: String)
    fun formatReferences(refs: List<Reference>): String {
        if (refs.isEmpty()) return "empty"
        return refs.joinToString { it.title }
    }
    fun unrelatedNetworkOperation() {
        URL("https://example.com")
    }
}
"""
        task = ("Implement the formatReferences(refs: List<Reference>) function "
                "in " + target + ".")
        from unittest.mock import patch
        with patch.object(repair.pathlib.Path, "read_text", return_value=source):
            files, index = repair.context_files(
                [target, "app/src/main/shaders/triangle.frag"], task
            )
        self.assertEqual(list(files), [target])
        self.assertIn("fun formatReferences", files[target])
        self.assertIn("import java.net.URL", files[target])
        self.assertNotIn("unrelatedNetworkOperation", files[target])
        self.assertNotIn("triangle.frag", str(index))
        self.assertLess(len(files[target]), 1800)

    def test_large_explicit_target_uses_focused_function_context(self):
        target = "app/src/main/java/com/ashen/ai/EngineStudioActivity.kt"
        source = ("package com.ashen.ai\n"
                  "object EngineStudioActivity {\n"
                  "    fun setObjectColor(color: Int) {\n"
                  "        currentColor = color\n"
                  "    }\n"
                  "    fun unrelatedFunction() { println(\"unrelated\") }\n"
                  "}\n" + ("// unrelated source padding\n" * 700))
        task = ("Extend setObjectColor(color: Int) in " + target +
                " to apply the selected component material.")
        from unittest.mock import patch
        with patch.object(repair, "tracked_sources", return_value=[target]), \
             patch.object(repair.pathlib.Path, "read_text", return_value=source), \
             patch.dict(repair.os.environ, {"ASHEN_TARGET_FILES": target}):
            files, index = repair.context_files([target], task)
        self.assertEqual(list(files), [target])
        self.assertIn("FOCUSED TARGET CONTEXT", files[target])
        self.assertIn("fun setObjectColor", files[target])
        self.assertNotIn("unrelatedFunction", files[target])
        self.assertLess(len(files[target]), repair.MAX_TOTAL)

    def test_feature_context_prefers_engine_sources_over_matching_test_files(self):
        mesh = "app/src/main/java/com/ashen/ai/MeshData.kt"
        studio = "app/src/main/java/com/ashen/ai/EngineStudioActivity.kt"
        furniture = "app/src/main/java/com/ashen/ai/ProceduralFurniture.kt"
        test = "app/src/test/java/com/ashen/ai/ComponentColorTest.kt"
        sources = {
            mesh: "package com.ashen.ai\\ndata class MeshData(val vertices: List<Float>)\\n",
            studio: "package com.ashen.ai\\nfun setComponentColor(component: String, color: Int) {}\\n",
            furniture: "package com.ashen.ai\\nfun createStandardChair() {}\\n",
            test: "package com.ashen.ai\\nclass ComponentColorTest { fun chairPartsKeepIndependentColors() {} }\\n",
        }
        task = ("Implement per-component color support for a chair model, inspect meshes "
                "and materials, add unit and integration tests.")
        from unittest.mock import patch
        with patch.object(repair.pathlib.Path, "read_text", autospec=True,
                          side_effect=lambda self, **kwargs: sources[str(self)]):
            files, index = repair.context_files([test, furniture, studio, mesh], task)
        selected = list(files)
        self.assertIn(mesh, selected)
        self.assertIn(studio, selected)
        self.assertLess(selected.index(mesh), selected.index(test) if test in selected else len(selected))
        self.assertLess(selected.index(studio), selected.index(test) if test in selected else len(selected))
        self.assertLessEqual(len(files), repair.MAX_CONTEXT_FILES)
        self.assertLessEqual(sum(map(len, files.values())), repair.MAX_TOTAL)

    def test_default_feature_context_does_not_send_test_sources_without_test_request(self):
        mesh = "app/src/main/java/com/ashen/ai/MeshData.kt"
        test = "app/src/test/java/com/ashen/ai/ComponentColorTest.kt"
        sources = {
            mesh: "package com.ashen.ai\\ndata class MeshData(val color: Int)\\n",
            test: "package com.ashen.ai\\nclass ComponentColorTest { val color = 1 }\\n",
        }
        task = "Implement per-component color support in MeshData."
        from unittest.mock import patch
        with patch.object(repair.pathlib.Path, "read_text",
                          side_effect=lambda self, **kwargs: sources[str(self)]):
            files, _ = repair.context_files([test, mesh], task)
        self.assertIn(mesh, files)
        self.assertNotIn(test, files)

    def test_diff_parser_strips_apply_patch_end_of_file_sentinel(self):
        patch = "\n".join([
            "diff --git a/example.kt b/example.kt",
            "--- a/example.kt",
            "+++ b/example.kt",
            "@@ -1,1 +1,1 @@",
            "-old",
            "+new",
            "*** End of File ***",
            "",
        ])
        normalized = repair.strip_diff_sentinels(patch)
        self.assertNotIn("*** End of File ***", normalized)
        self.assertIn("+new", normalized)

    def test_unit_test_sources_are_editable_by_repair_agent(self):
        test_path = "app/src/test/java/com/ashen/ai/ComponentColorTest.kt"
        self.assertIn("app/src/test/java/", repair.ALLOWED_PREFIXES)
        self.assertTrue(any(test_path.startswith(prefix) for prefix in repair.ALLOWED_PREFIXES))

    def test_completion_budget_is_bounded(self):
        self.assertEqual(repair.MAX_COMPLETION_TOKENS, 1024)
        self.assertEqual(repair.MAX_PROMPT_TOKENS + repair.MAX_COMPLETION_TOKENS, 6624)


if __name__ == "__main__":
    unittest.main()
