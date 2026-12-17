"""Paired point scores. A case contains cycle, station, observation, method values and lead."""

from collections import Counter, defaultdict
from math import sqrt
from random import Random
from statistics import fmean

from acquire import PLAN


def ratio(a, b):
    return a / b if b else None


def occurrence(pairs):
    threshold = PLAN["event_mm"]
    return table((y >= threshold, x >= threshold) for y, x in pairs)


def table(events):
    counts = Counter(events)
    h, m, f, c = (counts[k] for k in [(True, True), (True, False), (False, True), (False, False)])
    return dict(hits=h, misses=m, false_alarms=f, correct_negatives=c, pod=ratio(h, h+m),
                far=ratio(f, h+f), csi=ratio(h, h+m+f), frequency_bias=ratio(h+f, h+m))


def summarize(cases, rain=False):
    if not cases:
        return {"n": 0}
    result = {"n": len(cases), "stations": len({s for _, s, _, _, _ in cases})}
    for method in cases[0][3]:
        errors = [values[method] - y for _, _, y, values, _ in cases]
        by_station = defaultdict(list)
        for (_, key, _, _, _), error in zip(cases, errors):
            by_station[key].append(abs(error))
        scores = dict(mae=fmean(map(abs, errors)), bias=fmean(errors),
                      rmse=sqrt(fmean(e*e for e in errors)),
                      station_mae=fmean(fmean(v) for v in by_station.values()))
        if rain:
            scores.update(occurrence((y, values[method]) for _, _, y, values, _ in cases))
        result[method] = scores
    return result


def paired(cases, calendar, method, reference, block=2, draws=2000, seed=38, csi=False):
    """Circular moving blocks over scheduled initializations including empty cycles."""
    if len(calendar) < 2 * block or len({x[0] for x in cases}) < 2 * block:
        return None
    # CSI is a ratio of pooled counts, not an average of station scores.
    def contributions(name):
        sums, counts = Counter(), Counter()
        for run, _, y, values, _ in cases:
            if csi:
                actual, predicted = y >= PLAN["event_mm"], values[name] >= PLAN["event_mm"]
                sums[run] += actual and predicted
                counts[run] += actual or predicted
            else:
                sums[run] += abs(values[name] - y)
                counts[run] += 1
        return [(sums[d], counts[d]) for d in calendar]

    left, right = contributions(method), contributions(reference)

    def difference(indices):
        a = b = c = d = 0
        for index in indices:
            x, y = left[index]
            u, v = right[index]
            a += x
            b += y
            c += u
            d += v
        if b and d:
            return a/b - c/d

    n = len(calendar)
    random = Random(seed)
    estimates = []
    for _ in range(draws):
        cycles = []
        while len(cycles) < n:
            start = random.randrange(n)
            cycles.extend((start+j) % n for j in range(block))
        delta = difference(cycles[:n])
        if delta is not None:
            estimates.append(delta)
    if not estimates:
        return None
    estimates.sort()
    return dict(delta=difference(range(n)), draws=len(estimates),
                interval=[estimates[int(q*(len(estimates)-1))] for q in (0.025, 0.975)])
