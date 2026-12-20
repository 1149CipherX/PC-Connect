package com.pcconnect.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcHostInputTest {
    @Test
    fun acceptsHostnameAndOptionalPortAndTrimsNameAndAddress() {
        val result = PcHostInput.parse("  Office PC ", " office-pc.local ", "3389")

        assertTrue(result is HostParseResult.Valid)
        val host = (result as HostParseResult.Valid).host
        assertEquals("Office PC", host.name)
        assertEquals("office-pc.local", host.address)
        assertEquals(3389, host.port)
        assertEquals("office-pc.local:3389", host.endpointLabel())
    }

    @Test
    fun acceptsAddressWithoutInventingDefaultPort() {
        val result = PcHostInput.parse("Desktop", "192.168.1.20", "")

        assertTrue(result is HostParseResult.Valid)
        val host = (result as HostParseResult.Valid).host
        assertNull(host.port)
        assertEquals(ProtocolDefaults.CONTROL_PORT, host.effectiveControlPort())
        assertEquals("192.168.1.20", host.endpointLabel())
    }

    @Test
    fun editingHostAddressClearsStalePairingCredentials() {
        val paired = PcHost(
            id = "id-1",
            name = "Desk",
            address = "192.168.1.20",
            certSha256 = "AABBCCDD",
            authToken = "secret",
        )
        val renameOnly = PcHostInput.parse("Desk 2", "192.168.1.20", "", existingHost = paired)
        assertTrue(renameOnly is HostParseResult.Valid)
        assertTrue((renameOnly as HostParseResult.Valid).host.isPaired)

        val ipChanged = PcHostInput.parse("Desk 2", "192.168.1.99", "", existingHost = paired)
        assertTrue(ipChanged is HostParseResult.Valid)
        assertTrue(!(ipChanged as HostParseResult.Valid).host.isPaired)
    }

    @Test
    fun acceptsIpv6Addresses() {
        assertTrue(PcHostInput.parse("IPv6", "fe80::1", "5900") is HostParseResult.Valid)
        assertTrue(PcHostInput.parse("Bracketed", "[::1]", "") is HostParseResult.Valid)
    }

    @Test
    fun rejectsMissingNameAndAddress() {
        val missingName = PcHostInput.parse(" ", "host", "")
        assertTrue(missingName is HostParseResult.Invalid && missingName.field == HostInputField.NAME)

        val missingAddress = PcHostInput.parse("PC", "  ", "")
        assertTrue(missingAddress is HostParseResult.Invalid && missingAddress.field == HostInputField.ADDRESS)
    }

    @Test
    fun rejectsAddressWithWhitespaceUrlOrEmbeddedPort() {
        listOf(
            "host name",
            "http://192.168.1.20",
            "192.168.1.20:3389",
            "192.168.1.999",
            "192.168.1",
            "bad..host",
        ).forEach { address ->
            val result = PcHostInput.parse("PC", address, "")
            assertTrue(
                "Address '$address' should be rejected",
                result is HostParseResult.Invalid && result.field == HostInputField.ADDRESS,
            )
        }
    }

    @Test
    fun rejectsMalformedOrOutOfRangePorts() {
        listOf("abc", "0", "65536", "-2").forEach { port ->
            val result = PcHostInput.parse("PC", "host", port)
            assertTrue(
                "Port '$port' should be rejected",
                result is HostParseResult.Invalid && result.field == HostInputField.PORT,
            )
        }
    }
}
