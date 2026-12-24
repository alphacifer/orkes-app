package com.orkes.remote.noise

class NoiseException(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        REJECTED,

        TRUNCATED,

        TOO_LARGE,

        INVALID_KEY,
    }
}
