"""Write a compact benchmark, or compare matched groups with a previous snapshot."""

import argparse
import csv
import json
import sys
from pathlib import Path

COLUMNS = ["group", "n", "cases", "GFS", "IFS", "blend", "scalar", "mean_peaks", "csi", "bias", "dataset_sha256"]


def snapshot(results, stream):
    writer = csv.writer(stream, lineterminator="\n")
    writer.writerow(COLUMNS)
    for group, row in sorted(results["scores"].items()):
        if group.rsplit("/", 1)[1] == "boundary":
            continue
        scores = [row.get(m, {}).get("mae") for m in COLUMNS[3:8]]
        scores.extend([row["blend"].get("csi"), row["blend"]["bias"]])
        writer.writerow([group, row["n"], row["cases"]] +
                        [round(x, 7) if x is not None else "" for x in scores] + [results["dataset_sha256"]])


def changes(results, stream):
    old = {row["group"]: row for row in csv.DictReader(stream)}
    if {row["dataset_sha256"] for row in old.values()} != {results["dataset_sha256"]}:
        raise ValueError("Underlying observations, forecasts or design differ. Re-run both revisions on one dataset.")
    new = results["scores"]
    for group in sorted(set(old) | set(new)):
        if group.endswith("/boundary"):
            continue
        before, after = old.get(group, {}), new.get(group, {})
        if before.get("cases") != after.get("cases"):
            yield dict(group=group, status="coverage changed", old=int(before.get("n", 0)), new=after.get("n", 0))
            continue
        for metric, name in (("mae", "blend"), ("csi", "csi"), ("bias", "bias")):
            value = after["blend"].get(metric)
            if value is None or not before[name]:
                if (value is None) != (not before[name]):
                    yield dict(group=group, metric=metric, status="availability changed")
                continue
            delta = round(round(value, 7) - float(before[name]), 7)
            if delta:
                yield dict(group=group, metric=metric, delta=delta)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("results", type=Path)
    parser.add_argument("--against", type=Path)
    args = parser.parse_args()
    results = json.loads(args.results.read_text())
    if args.against:
        with args.against.open() as baseline:
            print(json.dumps(list(changes(results, baseline)), indent=2))
    else:
        snapshot(results, sys.stdout)
