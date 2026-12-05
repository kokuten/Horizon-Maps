# Orbis REST API migration plan

Target branch: `orbis-migration`

## Product constraints

- No paid TomTom Android Maps & Navigation SDK.
- No offline map rendering or offline map packages.
- Keep the existing Valhalla offline route engine and downloaded routing packs.
- Replace the app's legacy TomTom REST API usage with TomTom Orbis REST APIs where equivalent capabilities exist.
- Keep the existing Mapbox map renderer, Mapbox styles, overlays, and map token flow unchanged. Mapbox is not part of this migration.
- Use the user's ordinary TomTom API key for Orbis REST APIs and stay within the published Freemium monthly quotas.
- Keep all changes isolated from `main`.

## Confirmed Orbis API surfaces

| Capability | Orbis API | Published free monthly allowance |
| --- | --- | ---: |
| Online car routing | Routing API v3 | 20,000 |
| Type-ahead search | Places Search API Suggest | 10,000 |
| Resolved search / nearby discovery | Places Search API Discover | 5,000 |
| Place details | Places Search API Details | 5,000 |
| Geocoding / reverse geocoding | Orbis Geocoding APIs | 20,000 each |

These are account-level product quotas shown on TomTom's pricing page; they are not a guarantee of unlimited free use. Add request caching, debounce, deduplication, and graceful quota-exhaustion handling. Do not silently fall back to a billable legacy API.

## Architecture decisions

1. Do not add the TomTom Android SDK or MapLibre. Keep Mapbox as the map renderer and leave its Gradle dependency, Maven credentials, token setup, styles, and renderer code untouched.
2. Keep Valhalla and offline route packs. Offline route calculation remains available.
3. Route online navigation through Orbis Routing API v3. Request `guidance: instructions` and `instructionPhonetics` where supported so the app can retain spoken turn-by-turn guidance. Parse the v3 route geometry, summary, instructions, and typed sections; do not assume the legacy TomTom response shape.
4. Replace legacy TomTom Search API endpoints with Places Search API v3: Suggest for type-ahead, Discover for complete queries / nearby POIs, and Details for selected-place enrichment.
5. Migrate geocoding and reverse geocoding to Orbis equivalents where the response provides the fields the app needs.
6. Audit speed limits, traffic overlays, incidents, along-route POIs, charging availability, and arrival-time calculations individually. Use Orbis endpoints only where response schema and free quota support the current UX. If an equivalent is unavailable, retain the existing independent provider where appropriate or disable that specific feature explicitly; do not claim it has migrated.
7. Preserve saved preferences and existing Mapbox settings. No Mapbox preference migration is required.
8. Update setup/onboarding and key validation only as needed to explain that the ordinary TomTom API key is used for Orbis REST APIs. Never ask users for an SDK key.

## Repository audit (starting point)

- `app/build.gradle.kts`: keep Mapbox Maps SDK and Valhalla dependencies.
- `settings.gradle.kts`: keep Mapbox Maven repository and download-token plumbing.
- `MapBinding.kt`: leave the Mapbox renderer and its custom overlays unchanged.
- `Geo.kt`: already contains partial Orbis code, but still prioritizes legacy TomTom Search and Routing endpoints. Routing v3 is POST-based and has a new response schema.
- `Mapbox.kt`: audit only for legacy TomTom online-service calls; do not remove Mapbox rendering code.
- `Prefs.kt`: retain all Mapbox token and renderer preferences unchanged.
- `ui/SetupScreen.kt`: preserve Mapbox setup. Update only TomTom API-key guidance if needed.
- `NavEngine.kt`: verify online route, reroute, traffic refresh, ETA, and Android Auto paths against the new provider; preserve offline Valhalla paths.

## Delivery sequence

1. Implement Orbis Routing v3 request/response adapter and parser tests using fixture responses.
2. Switch online route planning and rerouting to Orbis v3 while preserving guidance, route alternatives, waypoints, and supported route preferences.
3. Prioritize speed-limit and live-traffic behavior: use Routing v3 route sections for route-based speed limits and traffic delays; verify current Orbis Traffic v2 incident details and assess flow tiles for the Mapbox map.
4. Remove the legacy reverse-geocode speed-limit dependency only after a viable off-route driving solution is confirmed. Keep OSM / Mapbox fallback behavior where appropriate.
5. Leave search on its current provider unless a low-risk Orbis integration is justified; Google Maps share-to-app remains an acceptable destination-entry path. EV features are out of scope.
6. Build all supported variants, run unit tests, and verify offline Valhalla navigation and the unchanged Mapbox renderer.

## Progress status (2026-12-05)

- Online route planning and the Orbis Routing v3 response parser are implemented. Route-parser regression tests are present.
- Rerouting is **not yet field-tested**. Keep it marked pending; do not treat it as a confirmed defect or as verified.
- Search migration is intentionally deprioritized. Existing search may remain; Google Maps share-to-app is an acceptable way to pass destinations.
- EV charging features are explicitly out of scope and do not need migration.
- Orbis Routing API v3 documents `speedLimit` route sections containing maximum speed restrictions. The current `parseOrbisV3()` already reads `sections.speedLimit` / `speedRestrictions`; route-based speed limits therefore have a supported response shape, but actual field availability in device responses still needs verification.
- Orbis Routing API v3 also returns live-traffic route sections (`sections.traffic`) and route summary traffic delay. The current parser already maps these into route severity and delay segments; verify that the sections are present in actual responses and that the app consumes them correctly.
- Orbis Traffic API v2 Incident Details is already implemented in `Geo.kt` using `/maps/orbis/traffic/incidents/details?apiVersion=2`, with GeoJSON geometry and incident attributes. Audit its call sites / rendering and validate the Orbis v2 field names before changing it.
- Orbis Traffic API v2 also provides flow and incident vector/raster tiles. Assess whether flow tiles can be overlaid by the existing Mapbox renderer without replacing Mapbox.
- The current Orbis Reverse Geocoding v2 contract does not expose the legacy `returnSpeedLimit` parameter. Off-route speed-limit lookup is therefore still unresolved; retain the existing OpenStreetMap / Mapbox fallbacks and investigate a quota-conscious Orbis Routing v3 path-reconstruction lookup before removing the legacy reverse-geocoder call.
- Along-route POI search is not needed. EV-specific charging availability and charger metadata are out of scope.

## Important limitations

- Orbis Routing v3's request/response contract differs materially from the legacy Routing API. Guidance and supported route options must be verified against the current v3 schema.
- Offline routing remains, but offline map rendering is not required.
- Mapbox is intentionally retained. This project is not a Mapbox-to-MapLibre migration.
- Free monthly quotas can change and are subject to account/product terms. Implement caching and quota-aware error handling.
- Never commit API keys, Mapbox tokens, SDK credentials, signing keys, or other secrets.
