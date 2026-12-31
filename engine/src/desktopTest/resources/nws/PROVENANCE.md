# NWS fixture provenance

- **Source:** US National Weather Service (NWS), [active GeoJSON alerts](https://api.weather.gov/alerts/active).
- **Retrieved:** 2026-12-28 21:05:48 UTC using `ci/nws_alert_probe.py`.
- **Rights:** Public domain. Credit: Alerts: US National Weather Service, public domain. See the [NWS disclaimer](https://www.weather.gov/disclaimer).
- **Changes:** Each file contains a single feature copied from the national reply. The recorder removed its `properties.parameters` member and preserved all other fields and values.
- **Files:**

  - `polygon.json`: [Alert with a polygon](https://api.weather.gov/alerts/urn:oid:2.49.0.1.840.0.50d6165b3b1fcd144c0cdc3a02d671547054f5c7.001.1).
  - `zone-only.json`: [Alert with null geometry](https://api.weather.gov/alerts/urn:oid:2.49.0.1.840.0.03085d514e035ee21d39f00af4af4956f4ab9a74.001.1).
  - `update-with-references.json`: [Update with references](https://api.weather.gov/alerts/urn:oid:2.49.0.1.840.0.6a143fceba2f72207db9388276b98c633bbe7cd4.001.1).
  - `no-end.json`: [Alert with a null end time](https://api.weather.gov/alerts/urn:oid:2.49.0.1.840.0.193599fea99ac37a6a0153cf328273b0385e62fc.001.1).

The fixtures are available for offline tests.
