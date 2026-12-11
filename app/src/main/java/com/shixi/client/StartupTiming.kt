package com.shixi.client

import android.os.SystemClock
import android.util.Log

/** Timing only: never records media identifiers, URLs, account data or exception messages. */
internal object StartupTiming {
    private var started = 0L
    private var attempt = 0L
    /** [stage] is "preflight" for the UI's locate/grant check before an explicit play, "play" for the player. */
    @Synchronized fun begin(stage: String = "play") {
        started = SystemClock.elapsedRealtime()
        attempt++
        Log.i("ShixiStartup", "attempt=$attempt stage=$stage elapsedMs=0")
    }
    @Synchronized fun mark(stage: String) {
        if (started == 0L) return
        val elapsed = SystemClock.elapsedRealtime() - started
        if (elapsed > 30_000) return
        Log.i("ShixiStartup", "attempt=$attempt stage=$stage elapsedMs=$elapsed")
        if (stage == "playing") started = 0L
    }
}
