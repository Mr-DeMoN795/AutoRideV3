package com.example.service

/** Callback coordinator. Only the newest, unfinished attempt may publish or start more work. */
internal class DeviceEligibilityProbe {
    private var generation = 0L
    fun cancel() { generation++ }

    fun start(
        authenticate: ((() -> Boolean), (Boolean) -> Unit) -> Unit,
        readServer: (String, (Boolean?) -> Unit) -> Unit,
        scheduleTimeout: (() -> Unit) -> (() -> Unit),
        onResult: (DeviceEligibility) -> Unit
    ) {
        val attempt = ++generation
        var finished = false
        fun active() = generation == attempt && !finished
        var cancelTimeout: () -> Unit = {}
        fun finish(result: DeviceEligibility) {
            if (!active()) return
            finished = true
            cancelTimeout()
            onResult(result)
        }
        cancelTimeout = scheduleTimeout { finish(DeviceEligibility.UNKNOWN) }
        authenticate(::active) { authenticated ->
            if (active()) {
                if (!authenticated) finish(DeviceEligibility.UNKNOWN)
                else readServer("registered_devices") { first ->
                    if (active()) when (first) {
                        null -> finish(DeviceEligibility.UNKNOWN)
                        true -> finish(DeviceEligibility.CONFIRMED_USED)
                        false -> readServer("user_devices") { second ->
                            if (active()) finish(when (second) {
                                null -> DeviceEligibility.UNKNOWN
                                true -> DeviceEligibility.CONFIRMED_USED
                                false -> DeviceEligibility.CONFIRMED_UNUSED
                            })
                        }
                    }
                }
            }
        }
    }
}
