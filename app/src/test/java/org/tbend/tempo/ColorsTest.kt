package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Test

class ColorsTest {
    @Test fun noColourBecomesTheDefaultBlue() = assertEquals(Colors.NO_COLOR, Colors.shown(0))
    @Test fun aColourWithoutAlphaIsMadeOpaque() = assertEquals(0xFF0B8043.toInt(), Colors.shown(0x0B8043))
    @Test fun anOpaqueColourStays() = assertEquals(-16743553, Colors.shown(-16743553))
}
