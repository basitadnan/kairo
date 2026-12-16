package com.megaschedule.app.portal.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {
    private fun fixture(name: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/$name")
            ?: error("missing fixture $name")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun masksPersonalTextAndSecretsButKeepsStructure() {
        val redacted = SampleRedactor.redact(fixture("redactor_input.html"))

        // Structure survives.
        assertTrue(redacted.contains("new-widget-class"))
        assertTrue(redacted.contains("sis-unknown-grid"))
        assertTrue(redacted.contains("colspan=\"3\""))
        assertTrue(redacted.contains("No Final Marks are available."))

        // Personal text and marks are masked.
        assertFalse(redacted.contains("Ali"))
        assertFalse(redacted.contains("Raza"))
        assertFalse(redacted.contains("FA22"))
        assertFalse(redacted.contains("123"))
        assertFalse(redacted.contains("17.5"))
        assertFalse(redacted.contains("ali.raza"))
        assertFalse(redacted.contains("example.com"))

        // Tokens and scripts are gone; inline handlers keep only masked letter/digit shape.
        assertFalse(redacted.contains("SECRET_TOKEN"))
        assertFalse(redacted.contains("FAKE-SECRET"))
        assertFalse(redacted.contains("FAKE-TOKEN"))
        assertTrue(redacted.contains("synopsisForm"))
        assertFalse(redacted.contains("steal()"))
        assertTrue(redacted.contains("onclick=\"xxxxx()\""))
        assertFalse(redacted.contains("<script"))
    }
}
