package com.callacat.ourplay

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionParseTest {
    @Test
    fun parsesEveryProtocolInSample() {
        val body = javaClass.classLoader!!.getResourceAsStream("sample.txt")!!
            .bufferedReader().readText()
        val p = SubscriptionParser.parse(body, "t")
        assertNotNull(p)
        val byProto = p!!.nodes.groupingBy { it.protocol }.eachCount()
        println("total=${p.nodes.size} byProto=$byProto skipped=${p.skipped} bySkip=${p.skippedProtocols}")
        assertTrue(byProto["hysteria2"] == 2)
        assertTrue(byProto["tuic"] == 2)
        assertTrue(byProto["ss"] == 2)
    }
}
