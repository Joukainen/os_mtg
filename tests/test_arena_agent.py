import importlib.util
import pathlib
import unittest

SCRIPT = pathlib.Path(__file__).parents[1] / "scripts" / "arena_agent.py"
spec = importlib.util.spec_from_file_location("arena_agent", SCRIPT)
agent = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(agent)


class SuggestedActionsTests(unittest.TestCase):
    def test_failure_takes_priority_over_dependency(self):
        rows = [
            {"number": 15, "head": "network", "base": "main", "ci_state": "failure"},
            {"number": 16, "head": "client", "base": "network", "ci_state": "success"},
        ]
        actions = agent.suggested_actions(rows)
        self.assertTrue(any(level == "HIGH" and "PR #15" in message for level, message in actions))
        self.assertTrue(any(level == "DEPENDENCY" and "PR #16" in message for level, message in actions))

    def test_pending_and_unknown_are_not_reported_as_success(self):
        rows = [
            {"number": 1, "head": "a", "base": "main", "ci_state": "pending"},
            {"number": 2, "head": "b", "base": "main", "ci_state": "unknown"},
        ]
        actions = agent.suggested_actions(rows)
        self.assertIn(("WAIT", "PR #1: wait for checks; do not treat this branch as verified."), actions)
        self.assertIn(("VERIFY", "PR #2: no CI result is visible; run verification before review."), actions)

    def test_no_actions_for_successful_independent_pr(self):
        rows = [{"number": 3, "head": "feature", "base": "main", "ci_state": "success"}]
        self.assertEqual(agent.suggested_actions(rows), [])


    def test_branch_tree_inventory_counts_source_categories(self):
        pr = {"number": 42, "head": "feature-x", "head_sha": "abc123"}
        tree = {"tree": [
            {"path": "docs/PROTOCOL.md", "type": "blob"},
            {"path": "pom.xml", "type": "blob"},
            {"path": "src/main/java/A.java", "type": "blob"},
            {"path": "src/test/java/ATest.java", "type": "blob"},
            {"path": "src/main/resources/static/app.js", "type": "blob"},
            {"path": "src/main/java", "type": "tree"},
        ]}
        result = agent.summarize_branch_tree(pr, tree)
        self.assertEqual(result["path_count"], 5)
        self.assertEqual(result["java_count"], 1)
        self.assertEqual(result["test_count"], 1)
        self.assertEqual(result["static_count"], 1)
        self.assertIn("docs/PROTOCOL.md", result["markers"])

    def test_project_map_labels_missing_prs(self):
        lines = agent.render_project_map([{"number": 15, "head": "network"}])
        rendered = "\n".join(lines)
        self.assertIn("PR #15 (`network`)", rendered)
        self.assertIn("PR #16 (not in current open-PR response)", rendered)
        self.assertIn("not a substitute for reading", rendered)


if __name__ == "__main__":
    unittest.main()
