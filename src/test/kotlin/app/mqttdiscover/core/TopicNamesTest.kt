package app.mqttdiscover.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TopicNamesTest {
    @Test
    fun `levels keep empty levels and never normalize`() {
        assertEquals(listOf("", "a", "", "b", ""), TopicNames.levels("/a//b/"))
        assertEquals(listOf("Ä", " x "), TopicNames.levels("Ä/ x "))
    }

    @Test
    fun `topic name rules`() {
        assertNull(TopicNames.validateTopicName("plant/line-2/press"))
        assertNull(TopicNames.validateTopicName("a//b/"))
        assertEquals("Enter a topic.", TopicNames.validateTopicName(""))
        assertEquals("Wildcards (+ and #) can’t be used in a publish topic.", TopicNames.validateTopicName("a/+/b"))
        assertEquals("Topics can’t contain the null character (U+0000).", TopicNames.validateTopicName("a\u0000b"))
        assertEquals(
            "Too long: 65,536 bytes, the limit is 65,535.",
            java.util.Locale.getDefault().let { prev ->
                java.util.Locale.setDefault(java.util.Locale.GERMANY)
                try {
                    TopicNames.validateTopicName("x".repeat(65_536))
                } finally {
                    java.util.Locale.setDefault(prev)
                }
            },
        )
        assertNull(TopicNames.validateTopicName("x".repeat(65_535)))
    }

    @Test
    fun `filter rules`() {
        assertNull(TopicNames.validateFilter("plant/#"))
        assertNull(TopicNames.validateFilter("+/+/state"))
        assertNull(TopicNames.validateFilter("#"))
        assertEquals("# must be a whole level and the last one.", TopicNames.validateFilter("plant/#/x"))
        assertEquals("# must be a whole level and the last one.", TopicNames.validateFilter("plant#"))
        assertEquals("+ must be a whole level.", TopicNames.validateFilter("plant+/x"))
        assertEquals("Enter a topic filter.", TopicNames.validateFilter(""))
    }

    @Test
    fun `matching follows MQTT including dollar topics`() {
        assertTrue(TopicNames.matches("plant/#", "plant"))
        assertTrue(TopicNames.matches("plant/#", "plant/a/b"))
        assertTrue(TopicNames.matches("+/state", "/state"))
        assertFalse(TopicNames.matches("+/state", "a/b/state"))
        assertFalse(TopicNames.matches("#", "\$SYS/broker"))
        assertFalse(TopicNames.matches("+/broker", "\$SYS/broker"))
        assertTrue(TopicNames.matches("\$SYS/#", "\$SYS/broker"))
        assertTrue(TopicNames.matches("a/b", "a/b"))
        assertFalse(TopicNames.matches("a/b", "a/b/c"))
    }
}
