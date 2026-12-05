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
3. Replace legacy Search API calls with Places Search v3 and migrate geocoding.
4. Audit remaining TomTom endpoints and migrate only those with supported Orbis equivalents and acceptable free-tier quotas.
5. Build all supported variants, run unit tests, and verify offline Valhalla navigation and the unchanged Mapbox renderer.

## Progress status (2026-12-05)

- Online route planning and the Orbis Routing v3 response parser are implemented. Route-parser regression tests are present.
- Rerouting is **not yet field-tested**. Keep it marked pending; do not treat it as a confirmed defect or as verified.
- Search migration is the next implementation area. The current app still calls legacy Search API endpoints for type-ahead/full-text search, nearby POIs, chain lookup, charging availability, and reverse-geocoded speed limits.
- TomTom Places Search API v3 uses the session-aware Suggest → Discover → Details flow. Suggest and Discover are POST requests with JSON bodies and required `TomTom-Api-Key`, `TomTom-Api-Version: 3`, and `Attributes` headers. The response schema uses GeoJSON coordinates ([longitude, latitude]) and fields such as `title`, `subtitles`, `position`, and `distanceInMeters`; it is not compatible with the existing legacy `poi` / `address` parser without an adapter.
- Places Search API v3 does **not** support along-route search. The user has confirmed that along-route search is not required, so it should be removed from the migration target rather than preserved solely for that feature.
- The current Orbis Reverse Geocoding v2 contract does not expose the legacy `returnSpeedLimit` parameter. Speed-limit lookup therefore needs a separate supported data source or an explicit feature decision; do not silently assume this endpoint is equivalent.
- Charging availability and charger-specific connector/power metadata need a separate compatibility audit before changing their provider. Do not replace these with a generic nearby-place result if it would silently remove existing EV functionality.

## Important limitations

- Orbis Routing v3's request/response contract differs materially from the legacy Routing API. Guidance and supported route options must be verified against the current v3 schema.
- Offline routing remains, but offline map rendering is not required.
- Mapbox is intentionally retained. This project is not a Mapbox-to-MapLibre migration.
- Free monthly quotas can change and are subject to account/product terms. Implement caching and quota-aware error handling.
- Never commit API keys, Mapbox tokens, SDK credentials, signing keys, or other secrets.
