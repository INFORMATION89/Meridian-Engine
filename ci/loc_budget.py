#!/usr/bin/env python3
"""Fail if non-test Kotlin exceeds the budget in ci/loc_budget.txt (docs/designs/SIMPLIFY_PLAN.md).

Counts raw lines of tracked .kt files outside test source sets. The budget only goes down:
lower ci/loc_budget.txt in the same change that removes code.
"""
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TEST_MARKERS = ("Test/", "/test/", "/androidTest/")


def is_main_kotlin(path: str) -> bool:
    return path.endswith(".kt") and not any(marker in path for marker in TEST_MARKERS)


def count_lines() -> Counter:
    tracked = subprocess.run(
        ["git", "ls-files", "*.kt"], cwd=ROOT, check=True, capture_output=True, text=True
    ).stdout.split()
    totals: Counter = Counter()
    for path in filter(is_main_kotlin, tracked):
        text = (ROOT / path).read_text(encoding="utf-8")
        totals[path.split("/", 1)[0]] += text.count("\n") + (0 if text.endswith("\n") or not text else 1)
    return totals


def main() -> int:
    budget = int((ROOT / "ci" / "loc_budget.txt").read_text().strip())
    totals = count_lines()
    for module, lines in sorted(totals.items()):
        print(f"{module:28} {lines:6}")
    total = sum(totals.values())
    print(f"{'non-test Kotlin total':28} {total:6}  (budget {budget})")
    if total > budget:
        print(f"FAIL: {total - budget} lines over budget. Remove code, do not raise the budget.", file=sys.stderr)
        return 1
    if total < budget:
        print(f"Note: {budget - total} lines under budget; lower ci/loc_budget.txt to {total}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
