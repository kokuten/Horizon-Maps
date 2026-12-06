package com.headunit.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteGuidancePolicyTest {
    private fun step(maneuver: String) = Step(100.0, maneuver, "", "")

    @Test fun ordinaryRoutesKeepProviderWaypointInstructions() {
        val steps = listOf(step("TURN_LEFT"), step("WAYPOINT_REACHED"), step("WAYPOINT_LEFT"))
        assertEquals(steps, RouteGuidancePolicy.guidanceSteps(steps, isMyRoute = false))
    }

    @Test fun savedMyRoutesHideOnlyIntermediateWaypointMarkers() {
        val steps = listOf(
            step("DEPART"),
            step("WAYPOINT_REACHED"),
            step("TURN_LEFT"),
            step("WAYPOINT_LEFT"),
            step("ARRIVE")
        )
        assertEquals(
            listOf("DEPART", "TURN_LEFT", "ARRIVE"),
            RouteGuidancePolicy.guidanceSteps(steps, isMyRoute = true).map { it.maneuver }
        )
    }

    @Test fun waypointMarkerMatchingIsCaseInsensitive() {
        val steps = listOf(step("waypoint_reached"), step("Waypoint_Left"), step("TURN_RIGHT"))
        assertEquals(
            listOf("TURN_RIGHT"),
            RouteGuidancePolicy.guidanceSteps(steps, isMyRoute = true).map { it.maneuver }
        )
    }
}


class SignalGuidancePolicyTest {
    @org.junit.Test fun countsDistinctSignalsBeforeTheTurn() {
        assertEquals(2, SignalGuidancePolicy.countAtTurn(doubleArrayOf(100.0, 125.0, 220.0), 0.0, 220.0))
    }

    @org.junit.Test fun groupsMultipleLightsAtOneJunction() {
        assertEquals(2, SignalGuidancePolicy.countAtTurn(doubleArrayOf(100.0, 130.0, 240.0), 0.0, 240.0))
    }

    @org.junit.Test fun returnsZeroWhenTurnIsNotAtTheLastSignal() {
        assertEquals(0, SignalGuidancePolicy.countAtTurn(doubleArrayOf(100.0, 220.0), 0.0, 400.0))
    }

    @org.junit.Test fun ignoresSignalsAlreadyPassedAndBeyondTheTurn() {
        assertEquals(1, SignalGuidancePolicy.countAtTurn(doubleArrayOf(20.0, 100.0, 250.0), 50.0, 100.0))
    }

    @org.junit.Test fun refusesUnreasonablyHighOrdinals() {
        assertEquals(0, SignalGuidancePolicy.countAtTurn(DoubleArray(10) { it * 100.0 }, 0.0, 900.0))
    }

    @org.junit.Test fun groupsKerbsideSignalsWithinSeventyMetres() {
        assertEquals(2, SignalGuidancePolicy.countAtTurn(doubleArrayOf(100.0, 165.0, 260.0), 0.0, 260.0))
    }

    @org.junit.Test fun acceptsSignalSlightlyFartherFromManeuverPoint() {
        assertEquals(1, SignalGuidancePolicy.countAtTurn(doubleArrayOf(180.0), 0.0, 225.0))
    }
}
