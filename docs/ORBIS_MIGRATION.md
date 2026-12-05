# Orbis migration plan

Target branch: `orbis-migration`

## Product constraints

- No paid TomTom Android Maps & Navigation SDK.
- No offline map rendering or offline map packages.
- Keep the existing Valhalla offline route engine and downloaded routing packs.
- Replace the Mapbox map renderer and Mapbox-backed online services.
- Use TomTom Orbis REST APIs with the user's ordinary TomTom API key and stay within the published Freemium monthly quotas.
- Keep all changes isolated from `main`.

## Confirmed Orbis API surfaces

| Capability | Orbis API | Published free monthly allowance |
| --- | --- | ---: |
| Map rendering | Map Display API (vector tiles) | 200,000 |
| Online car routing | Routing API v3 | 20,000 |
| Type-ahead search | Places Search API Suggest | 10,000 |
| Resolved search / nearby discovery | Places Search API Discover | 5,000 |
| Place details | Places Search API Details | 5,000 |
| Geocoding / reverse geocoding | Orbis Geocoding APIs | 20,000 each |

These are account-level product quotas shown on TomTom's pricing page; they are not a guarantee of unlimited free use. Add request caching, debounce, deduplication, and graceful quota-exhaustion handling. Do not silently fall back to a billable legacy API.

## Architecture decisions

1. Use MapLibre Native on Android as the open-source renderer for Orbis vector tiles. Orbis vector styles are MapLibre-compatible. Do not add the TomTom Android SDK.
2. Keep Valhalla and offline route packs. Offline route calculation remains available, but the base map itself requires network access.
3. Route online navigation through Orbis Routing API v3. Request `guidance: instructions` and `instructionPhonetics` so the app can retain spoken turn-by-turn guidance. Parse the new GeoJSON route geometry, summary, instructions, and typed sections; do not assume the legacy TomTom response shape.
4. Replace legacy Search API endpoints with Places Search API v3: Suggest for type-ahead, Discover for complete queries / nearby POIs, and Details for selected place enrichment.
5. Move speed limits, traffic overlays, and incident details to Orbis endpoints only where the response schema and free quota support the current UX. If an Orbis equivalent is unavailable, mark the feature unavailable rather than calling the legacy API or Mapbox.
6. Preserve saved preferences and migrate Mapbox-specific settings without deleting user data.
7. Update setup/onboarding copy and key validation to explain that one ordinary TomTom API key is used for Orbis REST APIs. Never ask users for an SDK key.

## Repository audit (starting point)

- `app/build.gradle.kts`: Mapbox Maps SDK dependency; Valhalla dependency must remain.
- `settings.gradle.kts`: Mapbox Maven repository and download-token plumbing can be removed after the renderer replacement builds.
- `MapBinding.kt`: currently tightly coupled to Mapbox SDK types and needs a renderer abstraction / MapLibre implementation.
- `Geo.kt`: already contains partial Orbis code, but still prioritizes legacy TomTom Search and Routing endpoints. Routing v3 is POST-based and has a new response schema.
- `Mapbox.kt`: contains Mapbox-backed online routing/search/traffic/speed-limit helpers; remove those call paths as their Orbis replacements land.
- `Prefs.kt`: Mapbox token and migration preferences must be retained long enough to migrate existing installations safely.
- `ui/SetupScreen.kt`: currently tells users to obtain a Mapbox token; this must be rewritten for Orbis.
- `NavEngine.kt`: verify every online route, reroute, traffic refresh, ETA, and Android Auto path against the new provider; preserve offline Valhalla paths.

## Delivery sequence

1. Migrate Orbis REST contracts (routing v3 with guidance, Places v3, geocoding) and add parser tests using fixture responses.
2. Replace the Mapbox renderer with MapLibre + Orbis vector style; port route overlays, markers, camera, gestures, traffic, and custom layers.
3. Move remaining traffic / speed-limit / incident features to supported Orbis endpoints or disable unsupported legacy-only features explicitly.
4. Remove Mapbox SDK, token setup, Mapbox online fallbacks, and Mapbox Maven configuration.
5. Build all supported variants, run unit tests, and verify offline Valhalla navigation remains functional.

## Important limitations

- Orbis Routing v3 documents car routing and turn-by-turn guidance; its request/response contract differs materially from the legacy Routing API.
- Offline routing can remain, but offline base-map rendering is intentionally out of scope.
- A full Mapbox-to-MapLibre renderer replacement is not a dependency-only change. It must be validated before removing the existing renderer.
- Never commit API keys, Mapbox tokens, SDK credentials, signing keys, or other secrets.
