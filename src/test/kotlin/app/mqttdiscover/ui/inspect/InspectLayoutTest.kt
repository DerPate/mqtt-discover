package app.mqttdiscover.ui.inspect

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class InspectLayoutTest {
    @Test
    fun `history folds by default below 560 dp and the user's choice wins`() {
        assertEquals(true, historyFolded(null, 559.dp))
        assertEquals(false, historyFolded(null, 560.dp))
        assertEquals(false, historyFolded(false, 400.dp))
        assertEquals(true, historyFolded(true, 900.dp))
    }
}
