package com.voxglass.app

import com.voxglass.app.engine.VoiceInputArbiter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInputArbiterTest {

    @Test
    fun enforcesExclusiveOwnershipAndReentrantSameOwner() {
        val arbiter = VoiceInputArbiter()
        assertTrue(arbiter.isIdle())

        assertTrue(arbiter.acquire(VoiceInputArbiter.Owner.IME_VOICE))
        assertEquals(VoiceInputArbiter.Owner.IME_VOICE, arbiter.currentOwner())
        assertTrue(arbiter.acquire(VoiceInputArbiter.Owner.IME_VOICE))
        assertFalse(arbiter.acquire(VoiceInputArbiter.Owner.LIVE_SESSION))
        assertFalse(arbiter.release(VoiceInputArbiter.Owner.LIVE_SESSION))

        assertTrue(arbiter.release(VoiceInputArbiter.Owner.IME_VOICE))
        assertTrue(arbiter.isIdle())
        assertTrue(arbiter.acquire(VoiceInputArbiter.Owner.RECOGNITION_SERVICE))
        arbiter.forceReset()
        assertTrue(arbiter.isIdle())
    }
}
