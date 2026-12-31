# Status

One page about now. Replace old lines, don't add a log. The task list and where things stand are in [continue.md](../continue.md).

## Waiting for the owner

One line each, most important first. Ask the top one, and delete it once it's answered.

1. Air quality source (T7): use Open-Meteo's air quality service? It is free, needs no key, uses Europe's Copernicus (CAMS) data, and needs the credit "Copernicus Atmosphere Monitoring Service" shown with it. Recommended: yes.
2. Chance of rain in the blend (T6): show Open-Meteo's own chance of rain (from its model ensembles) next to the blend, rather than invent one from two models? Recommended: yes; it is honest and needs no new testing to explain.
3. Ship v0.1.0 as a GitHub Release zip and move Maven Central to v0.2? Maven needs your Sonatype account and a signing key (review O1).
4. Try AccuWeather with your own key (AW1 live check).
5. Close #108, an old handoff from 2026-12-19 that later handoffs replaced?
6. May agents pick small dependencies themselves? `RULES.md` 3.4 says yes, `continue.md` says to ask. Agents ask until this is settled.
