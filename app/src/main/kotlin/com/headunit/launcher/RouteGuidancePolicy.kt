package com.headunit.launcher

/** Removes routing-service markers for intermediate shaping points on a recorded My Route. */
object RouteGuidancePolicy {
    fun guidanceSteps(steps: List<Step>, isMyRoute: Boolean): List<Step> {
        if (!isMyRoute) return steps
        return steps.filterNot { step ->
            when (step.maneuver.uppercase()) {
                "WAYPOINT_REACHED", "WAYPOINT_LEFT" -> true
                else -> false
            }
        }
    }
}


/** Counts distinct traffic-signal groups between the car and a turn. */
object SignalGuidancePolicy {
    /**
     * Returns the ordinal of the signal at [turnOff] (1 = next signal, 2 = second, etc.).
     * Signals within 70 m are treated as one junction. Kerbside signal coordinates can
     * sit farther from the route maneuver point, so allow 55 m before / 30 m after it.
     * Returns 0 when the data does not support a reliable ordinal.
     */
    fun countAtTurn(offsets: DoubleArray, progress: Double, turnOff: Double): Int {
        var groups = 0
        var last = -1e9
        for (off in offsets) {
            if (off <= progress + 5.0) continue
            if (off > turnOff + 25.0) break
            if (off - last > 70.0) groups++
            last = off
        }
        return if (groups in 1..9 && last >= turnOff - 55.0) groups else 0
    }
}
