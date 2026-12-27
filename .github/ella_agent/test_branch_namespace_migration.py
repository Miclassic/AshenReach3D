import unittest
from urllib.parse import unquote

import branch_namespace_migration as migration


class FakeApi:
    def __init__(self):
        prefix = migration.PREFIX
        self.branches = [
            {"name": prefix + "/safe", "commit": {"sha": "1234567890"}},
            {"name": prefix + "/active", "commit": {"sha": "abcdef1234"}},
            {"name": prefix + "-progress", "commit": {"sha": "deadbeef00"}},
            {"name": "ella/safe", "commit": {"sha": "aaaaaaa000"}},
            {"name": "fix/empty-" + prefix + "-report-fields", "commit": {"sha": "bbbbbbb000"}},
            {"name": "integration/" + prefix + "-engine-restored", "commit": {"sha": "ccccccc000"}},
        ]
        self.pull_requests = [
            {"head": {"ref": prefix + "/active"}, "base": {"ref": "main"}}
        ]
        self.calls = []

    def __call__(self, method, path, body=None):
        self.calls.append((method, path, body))
        if path.startswith("/repos/demo/branches?"):
            return self.branches
        if path.startswith("/repos/demo/pulls?"):
            return self.pull_requests
        if method == "POST" and path.endswith("/rename"):
            old = unquote(path.split("/branches/", 1)[1].rsplit("/rename", 1)[0])
            target = body["new_name"]
            self.branches = [row for row in self.branches if row["name"] != old]
            self.branches.append({"name": target, "commit": {"sha": "1234567890"}})
            return {"name": target}
        raise AssertionError((method, path, body))


class BranchMigrationTests(unittest.TestCase):
    def test_detects_old_engine_and_assistant_tokens_anywhere(self):
        prefix = migration.PREFIX
        assistant = migration.ASSISTANT_PREFIX
        self.assertTrue(migration.is_legacy(prefix + "/topic"))
        self.assertTrue(migration.is_legacy("fix/empty-" + prefix + "-report"))
        self.assertTrue(migration.is_legacy("docs/" + assistant + "-roadmap"))
        self.assertFalse(migration.is_legacy("ella/topic"))
        self.assertFalse(migration.is_legacy("main"))

    def test_target_avoids_existing_names(self):
        target = migration.target_name(
            migration.PREFIX + "/safe", "1234567890", {"ella/safe"}
        )
        self.assertEqual(target, "ella-legacy/safe")

    def test_open_pr_head_is_preserved_and_other_names_are_normalized(self):
        fake = FakeApi()
        original_sleep = migration.time.sleep
        migration.time.sleep = lambda _seconds: None
        try:
            result = migration.migrate(fake, "demo")
        finally:
            migration.time.sleep = original_sleep

        self.assertEqual(
            result["renamed"],
            [
                (migration.PREFIX + "/safe", "ella-legacy/safe"),
                (migration.PREFIX + "-progress", "ella/progress"),
                ("fix/empty-" + migration.PREFIX + "-report-fields", "fix/empty-ella-report-fields"),
                ("integration/" + migration.PREFIX + "-engine-restored", "integration/ella-engine-restored"),
            ],
        )
        self.assertEqual(
            result["skipped_open_pr_heads"], [migration.PREFIX + "/active"]
        )
        self.assertEqual(result["failures"], [])
        self.assertIn(
            migration.PREFIX + "/active", {row["name"] for row in fake.branches}
        )


if __name__ == "__main__":
    unittest.main()
