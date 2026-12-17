package app.opendocument.droid.background

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSizeSettingTest {

    @Test
    fun thePhonesFontSizeStartsAtTheNearestStep() {
        assertEquals(1f, TextSizeSetting.nearest(1f))
        assertEquals(1.15f, TextSizeSetting.nearest(1.1f))
        assertEquals(1.3f, TextSizeSetting.nearest(1.3f))
        assertEquals(2f, TextSizeSetting.nearest(2f))
        assertEquals(0.85f, TextSizeSetting.nearest(0.85f))
    }

    @Test
    fun aSizeOutsideTheStepsIsHeldToTheEnds() {
        assertEquals(0.75f, TextSizeSetting.nearest(0.5f))
        assertEquals(3f, TextSizeSetting.nearest(4f))
    }

    @Test
    fun theStepsRunFrom75To300Percent() {
        assertEquals(
            listOf(75, 85, 100, 115, 130, 150, 175, 200, 250, 300),
            TextSizeSetting.STEPS.map { TextSizeSetting.percent(it) },
        )
    }

    @Test
    fun stepsStopAtEitherEnd() {
        assertEquals(1.15f, TextSizeSetting.step(1f, 1))
        assertEquals(0.85f, TextSizeSetting.step(1f, -1))
        assertEquals(3f, TextSizeSetting.step(3f, 1))
        assertEquals(0.75f, TextSizeSetting.step(0.75f, -1))
    }
}
