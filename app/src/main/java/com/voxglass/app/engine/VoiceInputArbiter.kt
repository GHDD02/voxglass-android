package com.voxglass.app.engine

import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates exclusive access to the microphone and TinyASR live decoder across
 * in-app recording, keyboard voice input, and system RecognitionService clients.
 */
class VoiceInputArbiter {
    enum class Owner {
        NONE,
        LIVE_SESSION,
        IME_VOICE,
        RECOGNITION_SERVICE
    }

    private val ownerRef = AtomicReference(Owner.NONE)

    fun currentOwner(): Owner = ownerRef.get()

    fun isIdle(): Boolean = ownerRef.get() == Owner.NONE

    fun acquire(requested: Owner): Boolean {
        if (requested == Owner.NONE) return false
        return ownerRef.compareAndSet(Owner.NONE, requested) || ownerRef.get() == requested
    }

    fun release(owner: Owner): Boolean {
        if (owner == Owner.NONE) return false
        return ownerRef.compareAndSet(owner, Owner.NONE)
    }

    fun forceReset() {
        ownerRef.set(Owner.NONE)
    }
}
