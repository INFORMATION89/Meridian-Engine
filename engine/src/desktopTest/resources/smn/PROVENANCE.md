# SMN fixture provenance

- **Source:** Servicio Meteorológico Nacional (SMN), CAP alert feed `https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php` (Atom) and its newest message file `https://smn.conagua.gob.mx/tools/PHP/feedsmn/FILES/xml_cap/avisossmn-lluvias--20261202-075606_cap.xml`.
- **Retrieved:** 2026-12-06 by GitHub Actions run 47624349298 (`.github/workflows/smn-alert-live.yml`, `record=true`, job on ubuntu-24.04) using `ci/smn_record_fixture.py`. The run printed the redacted files to its log and they were copied from there.
- **Licence:** CC BY 4.0 (the feed's own `<rights>` element). Credit: Servicio Meteorológico Nacional (SMN), https://smn.conagua.gob.mx. Changes: trimmed and redacted as below.
- **Files:**
  - `cap.php.xml`: the feed trimmed to its 5 newest `<entry>` elements (471 in the feed that day). Nothing else changed.
  - `newest_cap.xml`: the newest message with every `<parameter>` and `<contact>` element removed (4 elements; SMN's messages name the forecasters). Nothing else changed. Only blank lines remain where they were.
- **Used by:** `SmnRealFixtureTest` (offline). The tests never contact SMN.
- **Finding from the same run (S5d):** real messages can be large (the 20 newest ranged from 1.6 KB to about 476 KB, polygons of tens of thousands of points). Meridian's former 256 KB per-message cap rejected the biggest ones as `SOURCE_RESPONSE_INVALID`. The cap is now 2 MB; `SmnAlertServiceTest` covers a 500 KB+ message with generated points. The large messages themselves are not committed.
