package com.headunit.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbisRouteParserTest {
    @Test fun parsesGeoJsonCoordinatesAsLongitudeThenLatitudeAndJoinsLegs() {
        val response = JSONObject()
            .put("legs", JSONArray()
                .put(JSONObject().put("path", JSONObject().put("coordinates", JSONArray()
                    .put(JSONArray().put(139.7000).put(35.6800))
                    .put(JSONArray().put(139.7010).put(35.6810)))))
                .put(JSONObject().put("path", JSONObject().put("coordinates", JSONArray()
                    .put(JSONArray().put(139.7010).put(35.6810))
                    .put(JSONArray().put(139.7020).put(35.6820))))))
            .put("summary", JSONObject().put("lengthInMeters", 300.0).put("travelDurationInSeconds", 60.0))

        val route = TomTomRest.parseOrbisV3(response)

        assertEquals(3, route.pts.size)
        assertEquals(35.6800, route.pts.first().lat, 0.0000001)
        assertEquals(139.7000, route.pts.first().lon, 0.0000001)
        assertEquals(35.6820, route.pts.last().lat, 0.0000001)
        assertEquals(139.7020, route.pts.last().lon, 0.0000001)
        assertTrue(route.cum.last() > 200.0)
        assertEquals("tomtom", route.from)
    }

    @Test fun mapsLaneMergeInstructionsToDirectionalManeuvers() {
        val response = JSONObject()
            .put("legs", JSONArray().put(JSONObject().put("path", JSONObject().put("coordinates", JSONArray()
                .put(JSONArray().put(139.7000).put(35.6800))
                .put(JSONArray().put(139.7010).put(35.6810))))))
            .put("instructions", JSONArray()
                .put(JSONObject().put("maneuver", "mergeLeftLane").put("routeOffsetInMeters", 25.0))
                .put(JSONObject().put("maneuver", "mergeRightLane").put("routeOffsetInMeters", 100.0)))

        val route = TomTomRest.parseOrbisV3(response)

        assertEquals("KEEP_LEFT", route.steps[0].maneuver)
        assertEquals("KEEP_RIGHT", route.steps[1].maneuver)
    }
}
