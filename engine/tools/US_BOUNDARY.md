# US alert boundary data

The bundled outline comes from Natural Earth's 1:10m admin-0 countries dataset, which is in the public domain.

- Input: [ne_10m_admin_0_countries.geojson](https://github.com/nvkelso/natural-earth-vector/blob/master/geojson/ne_10m_admin_0_countries.geojson)
- SHA-256: `239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255`
- Terms: [Natural Earth terms of use](https://www.naturalearthdata.com/about/terms-of-use/)

Regenerate with `python3 engine/tools/generate_us_boundary.py INPUT engine/src/commonMain/kotlin/io/meridian/alerts/UsBoundaryData.kt`.

The generator includes the United States, Puerto Rico, the US Virgin Islands, Guam, the Northern Mariana Islands and American Samoa. It retains all vertices on edges shared with Canada and Mexico and simplifies other edges with a 2 km tolerance. Coordinates are rounded to six decimals. The generated file contains 369 rings, including three with protected borders.
