# Storm test results, 2026-12-28

**Model:** OpenAI GPT‑6 (Codex). The exact assigned identifier is unavailable.

Source reports in the standalone storm-test folder are `RESULTS.md`, `RESULTS_US_24.md`, `CEILING.md` and `US_START.md`. Wet means at least 0.2 mm in 30 minutes. Critical success index (CSI) is hits divided by hits plus misses plus false alarms.

| Sample and deciding lead | Moving rain CSI | Now continues CSI | Forecast CSI | Decision |
|---|---:|---:|---:|---|
| Mexico City, 0–30 min, start labels | 0.288 | 0.320 | 0.211 ECMWF | Stop |
| Mexico City, 0–30 min, end labels | 0.289 | 0.312 | 0.251 ECMWF | Stop |
| US initial 12 storms, 30–60 min | 0.400 | 0.278 | 0.454 RRFS | Unclear, 7/12 joint wins, 22.5-minute median onset gap |
| US extended 24 storms, 30–60 min | 0.468 | 0.402 | 0.442 RRFS | Unclear, 9/24 joint wins versus 18 required, 20-minute median onset gap versus 7.5 allowed |

- Mexico label alignment was unresolved. The learning variant had higher leave-one-date-out MSE in all four label-by-lead checks. Start-label baseline/variant MSE was 0.1463/0.1625 and 0.1556/0.1749. End-label MSE was 0.1511/0.1696 and 0.1621/0.1837.
- US extended paired samples were 524 and 452. At 0–30 min the moving-rain, now-continues and RRFS CSIs were 0.643, 0.569 and 0.427. Moving rain won 13/24 jointly. At 30–60 min it won 7/12 of the original storms and 2/12 of the additions. It matched 13/34 observed onsets.
- The complete-scan in-window US ceiling retained 0 of 524 and 0 of 452 half hours, and 0 of 34 onsets. Mexico retained 855/799 half hours for start labels and 879/810 for end labels. In-window point CSI was 0.285/0.294 for start labels and 0.329/0.342 for end labels. The 3×3 mean scored 0.282/0.290 and 0.324/0.335, respectively.
- The separate US radar-start check reused 561 scans and fetched 447 (308,331,954 bytes). Of 34 gauge onsets, the point pixel found 22, was already wet at the first scan for 10 and missed 2. The 3×3 mean found 14, was already wet for 18 and missed 2. Median gaps among found onsets were 15 and 20 minutes, or 25 and 30 minutes with early and missed cases assigned 30 minutes. Counts within 7.5 minutes were 7 and 3.
- Hold rain nowcasting and training. The 24-storm extension supersedes the 12-storm decision check. Do not repeat these cases to seek a passing result.

Credits to NOAA (MRMS, USCRN, satellite and RRFS), UNAM (RUOA/PEMBU) and Open-Meteo.
