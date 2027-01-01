# Third-party notices

Meridian's experimental JVM desktop application image currently includes SLF4J API 2.0.19, transitively through its runtime dependency graph. The following license text is reproduced from `META-INF/LICENSE.txt` inside the distributed `slf4j-api-2.0.19.jar`.

## SLF4J API 2.0.19

Project: https://www.slf4j.org/  
Source and license information: https://www.slf4j.org/license.html  
License: MIT

```text
Copyright (c) 2004-2023 QOS.ch
All rights reserved.

Permission is hereby granted, free  of charge, to any person obtaining
a  copy  of this  software and  associated documentation files (the
"Software"), to  deal in  the Software without  restriction, including
without limitation  the rights  to use, copy, modify,  merge, publish,
distribute,  sublicense, and/or sell  copies of  the Software,  and to
permit persons to whom the Software  is furnished to do so, subject
to the following conditions:

The  above copyright  notice and  this permission  notice shall be
included in all copies or substantial portions of the Software.

THE  SOFTWARE IS  PROVIDED  "AS IS", WITHOUT  WARRANTY OF ANY  KIND,
EXPRESS OR  IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY,    FITNESS    FOR    A PARTICULAR    PURPOSE    AND
NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE
LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION
OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

This file records the license text found in the exact CI package artifact, rather than substituting a newer upstream copyright year. Re-run package inspection and update this inventory whenever shipped dependencies change.


## SQLite JDBC 3.53.4.0 and bundled SQLite native libraries

Desktop application images that use `meridian-storage-sqlite` contain org.xerial:sqlite-jdbc:3.53.4.0. The CLI does not ship it. The JAR bundles native SQLite JDBC libraries for multiple operating systems and architectures, including Linux, macOS, and Windows. Its embedded Maven metadata declares Apache License 2.0, and the exact JAR also contains the additional license text below. Preserve all of these notices when redistributing this JAR.

Project: https://github.com/xerial/sqlite-jdbc  
License declared in embedded POM: Apache-2.0  
Additional embedded license: BSD-style license for the Zentus JDBC implementation  
Bundled SQLite engine: SQLite is in the public domain; see https://sqlite.org/copyright.html.

### Zentus JDBC implementation

The following text is reproduced from META-INF/maven/org.xerial/sqlite-jdbc/LICENSE.zentus inside the inspected sqlite-jdbc-3.53.4.0.jar.

```text
Copyright (c) 2006, David Crawshaw.  All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions
are met:

1. Redistributions of source code must retain the above copyright
   notice, this list of conditions and the following disclaimer.
2. Redistributions in binary form must reproduce the above copyright
   notice, this list of conditions and the following disclaimer in
   the documentation and/or other materials provided with the
   distribution.

THIS SOFTWARE IS PROVIDED BY THE REGENTS AND CONTRIBUTORS ``AS IS'' AND
ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
ARE DISCLAIMED. IN NO EVENT SHALL THE REGENTS OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS
OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION)
HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT
LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY
OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF
SUCH DAMAGE.
```

The Apache-2.0 license text is provided in the distribution's LICENSE file. The SQLite public-domain dedication is not a restrictive third-party license; this notice records the bundled engine provenance.

## Runtime dependency inventory observed in the desktop packages

The following third-party runtime JARs were present in both inspected desktop app-image artifacts. The project-owned engine-desktop.jar and desktop-consumer.jar are not third-party dependencies.

- JetBrains annotations 23.0.0 — Apache-2.0.
- Kotlin standard library 2.4.21 — Apache-2.0.
- Kotlin coroutines core and SLF4J integration 1.11.0 — Apache-2.0.
- Kotlin I/O bytestring and core 0.9.1 — Apache-2.0.
- Kotlin serialization core and JSON 1.11.0 — Apache-2.0 (JSON added in Z1; included in the Android and iOS packages).
- kotlinx-datetime 0.7.1 — Apache-2.0 (added with the Open-Meteo source; included in the Android and iOS packages).
- Ktor 3.6.1 client, CIO, events, HTTP, IO, network, TLS, serialization, SSE, utilities and WebSocket modules — Apache-2.0.
- SQLDelight 2.4.1 runtime, JDBC driver and SQLite driver — Apache-2.0.
- SLF4J API 2.0.19 — MIT; exact license text is reproduced above.
- Xerial SQLite JDBC 3.53.4.0 — Apache-2.0, with the additional Zentus BSD-style text and bundled SQLite public-domain code.

The app-image bundles a Java runtime. Its runtime/legal directory contained 225 legal/attribution files in each inspected artifact. These include the applicable OpenJDK license and component notices; do not strip this directory from a redistributed app image.

## Runtime modules in the Android and iOS packages (L1)

Versions come from the resolved Gradle lockfiles (`engine/gradle.lockfile`, `meridian-storage-sqlite/gradle.lockfile`). The platform proof workflow's dependency-license audit generates a CycloneDX report of the declared licences. Verify notice inclusion in the exact distribution before a public release.

**Android (the AARs do not bundle these; an app that uses them gets them from Maven Central and Google).** Every module on the release runtime classpath of an app built from the distributed AARs (`samples/android-app/gradle-aar.lockfile`); `ci/android-package/inspect.py` fails if this list and that classpath differ.

Apache-2.0:

- `org.jetbrains.kotlin:kotlin-stdlib:2.4.21`
- `org.jetbrains:annotations:23.0.0`
- `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0`
- `org.jetbrains.kotlinx:kotlinx-coroutines-slf4j:1.11.0`
- `org.jetbrains.kotlinx:kotlinx-serialization-core:1.11.0`
- `org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0`
- `org.jetbrains.kotlinx:kotlinx-datetime:0.7.1`
- `org.jetbrains.kotlinx:kotlinx-io-core:0.9.1`
- `org.jetbrains.kotlinx:kotlinx-io-bytestring:0.9.1`
- `io.ktor:ktor-client-core:3.6.1`
- `io.ktor:ktor-client-android:3.6.1`
- `io.ktor:ktor-events:3.6.1`
- `io.ktor:ktor-http:3.6.1`
- `io.ktor:ktor-http-cio:3.6.1`
- `io.ktor:ktor-io:3.6.1`
- `io.ktor:ktor-network:3.6.1`
- `io.ktor:ktor-serialization:3.6.1`
- `io.ktor:ktor-sse:3.6.1`
- `io.ktor:ktor-utils:3.6.1`
- `io.ktor:ktor-websockets:3.6.1`
- `io.ktor:ktor-websocket-serialization:3.6.1`
- `app.cash.sqldelight:runtime:2.4.1` (storage AAR only)
- `app.cash.sqldelight:android-driver:2.4.1` (storage AAR only)
- `androidx.annotation:annotation:1.9.1` (storage AAR only)
- `androidx.sqlite:sqlite:2.7.1` (storage AAR only)
- `androidx.sqlite:sqlite-framework:2.7.1` (storage AAR only)

MIT (the licence text appears above):

- `org.slf4j:slf4j-api:2.0.19`

**iOS (`iosArm64` / `iosSimulatorArm64`; statically linked into `MeridianShared.xcframework`):**

- Kotlin/Native runtime and standard library 2.4.21 — Apache-2.0.
- kotlinx-coroutines core 1.11.0, kotlinx-serialization core and JSON 1.11.0, kotlinx-datetime 0.7.1, kotlinx-io core and bytestring 0.9.1 — Apache-2.0.
- atomicfu 0.33.0 — Apache-2.0.
- Ktor 3.6.1: client core, Darwin engine, events, http, http-cio, io, network, network-tls, serialization, sse, utils, websockets, websocket-serialization — Apache-2.0.
- No SQLDelight or SQLite on iOS (the storage module has no iOS target).

## Data sources and bundled map outlines

- **Forecast data:** Open-Meteo, licensed CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Project: https://open-meteo.com/. Credit text: "Weather data by Open-Meteo.com".
- **Air quality data:** Copernicus Atmosphere Monitoring Service (CAMS) through Open-Meteo, under the Licence to use Copernicus Products (https://ads.atmosphere.copernicus.eu/licences/licence-to-use-copernicus-products). Project: https://atmosphere.copernicus.eu/. Credit text, shown with the Open-Meteo credit: "Contains modified Copernicus Atmosphere Monitoring Service information [year of the data]. Neither the European Commission nor ECMWF is responsible for any use that may be made of the Copernicus information or data it contains."
- **Place data:** GeoNames, through Open-Meteo's geocoding, licensed CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Project: https://www.geonames.org/. Credit text: "Location data based on GeoNames".
- **US alert data:** US National Weather Service, public domain. Project: https://www.weather.gov/. Credit text: "Alerts: US National Weather Service, public domain".
- **AccuWeather (optional):** Forecasts from AccuWeather need the user's own API key. Meridian ships no key. Use is under AccuWeather's terms (https://developer.accuweather.com/documentation/terms-of-use). Your app must show AccuWeather's name and logo, linked to https://www.accuweather.com/. Credit text: "Weather data by AccuWeather".
- **Alert data (Mexico):** Servicio Meteorológico Nacional (SMN, CONAGUA), CAP feed `https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php`, licensed CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Credit shown with every alert result: "Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0". Meridian is not an official SMN channel; it filters alerts to a place and orders them without altering their text.
- **Country outlines:** Natural Earth 1:10m admin-0 countries, public domain (https://www.naturalearthdata.com/about/terms-of-use/). A simplified Mexico outline (at most 1 km of error) is bundled in `engine/src/commonMain/kotlin/io/meridian/alerts/MexicoBoundaryData.kt`, generated by `engine/tools/generate_mexico_boundary.py`. A simplified US outline is bundled in `engine/src/commonMain/kotlin/io/meridian/alerts/UsBoundaryData.kt`, generated by `engine/tools/generate_us_boundary.py` from the same dataset.
