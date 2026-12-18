package com.deepseek.fakeoff.session

/** In-memory facts; intentionally lost when the process dies. */
object SessionRuntime {
    @Volatile
    var guardServiceRunning: Boolean = false

    @Volatile
    var fakeOffActivityResumed: Boolean = false
}
