package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class MicLevelTest {
    @Test fun `silence is zero and loud audio saturates`() {
        assertEquals(0f, MicLevel.of(ByteArray(640), 640), 0f)
        val loud = ByteArray(640) { if (it % 2 == 1) 0x40 else 0 } // 0x4000 = half scale
        assertEquals(1f, MicLevel.of(loud, loud.size), 0f)
    }

    @Test fun `loudness puts a speaking voice well up the scale`() {
        fun levelAt(db: Double) = (Math.pow(10.0, db / 20) * 8.5).toFloat()
        assertEquals(0f, MicLevel.loudness(0f), 0f)
        assertEquals(0f, MicLevel.loudness(levelAt(-60.0)), 0f) // a quiet room
        assertEquals(0.8f, MicLevel.loudness(levelAt(-30.0)), 0.01f) // a normal voice
        assertEquals(1f, MicLevel.loudness(1f), 0f)
        assertTrue(MicLevel.loudness(levelAt(-40.0)) < MicLevel.loudness(levelAt(-35.0)))
    }
}
