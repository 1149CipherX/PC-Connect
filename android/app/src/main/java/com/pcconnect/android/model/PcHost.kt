package com.pcconnect.android.model

import java.util.UUID

object ProtocolDefaults {
    const val DISCOVERY_PORT = 48250
    const val CONTROL_PORT = 48251
    const val MEDIA_PORT = 48252
}

enum class TransportKind { WIFI, BLUETOOTH }

/** A saved PC endpoint, optionally paired with a pinned TLS certificate or Bluetooth RFCOMM address. */
data class PcHost(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val port: Int? = null,
    val hostId: String? = null,
    val mediaPort: Int = ProtocolDefaults.MEDIA_PORT,
    val certSha256: String? = null,
    val authToken: String? = null,
    val transport: TransportKind = TransportKind.WIFI,
    val bluetoothAddress: String? = null,
) {
    val isPaired: Boolean
        get() = when (transport) {
            TransportKind.WIFI -> !certSha256.isNullOrBlank() && !authToken.isNullOrBlank()
            TransportKind.BLUETOOTH -> !bluetoothAddress.isNullOrBlank() && !authToken.isNullOrBlank()
        }

    fun effectiveControlPort(): Int = port ?: ProtocolDefaults.CONTROL_PORT

    fun endpointLabel(): String = when (transport) {
        TransportKind.BLUETOOTH -> "Bluetooth · ${bluetoothAddress ?: address}"
        TransportKind.WIFI -> if (port == null) address else "$address:$port"
    }

    fun shortFingerprint(): String? {
        val fp = certSha256?.takeIf { it.length >= 16 } ?: return certSha256
        return (0 until 8).joinToString(":") { i -> fp.substring(i * 2, i * 2 + 2) }
    }
}

data class DiscoveredPc(
    val hostId: String,
    val name: String,
    val address: String,
    val controlPort: Int,
    val mediaPort: Int,
    val certSha256: String,
) {
    fun shortFingerprint(): String {
        if (certSha256.length < 16) return certSha256
        return (0 until 8).joinToString(":") { i -> certSha256.substring(i * 2, i * 2 + 2) }
    }
}

enum class HostInputField { NAME, ADDRESS, PORT }

sealed interface HostParseResult {
    data class Valid(val host: PcHost) : HostParseResult
    data class Invalid(
        val message: String,
        val field: HostInputField,
    ) : HostParseResult
}

/** Pure input validation kept independent of Android so it can be unit tested. */
object PcHostInput {
    private const val MAX_NAME_LENGTH = 60
    private const val MAX_ADDRESS_LENGTH = 253
    private val HOSTNAME_LABEL_REGEX = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val IPV6_CHARS_REGEX = Regex("^[0-9A-Fa-f:.%]+$")

    fun parse(
        nameInput: String,
        addressInput: String,
        portInput: String,
        existingHost: PcHost? = null,
    ): HostParseResult {
        val name = nameInput.trim()
        val address = addressInput.trim()
        val portText = portInput.trim()

        if (name.isEmpty()) {
            return HostParseResult.Invalid("Enter a name for this PC.", HostInputField.NAME)
        }
        if (name.length > MAX_NAME_LENGTH || name.any(Char::isISOControl)) {
            return HostParseResult.Invalid(
                "Name must be $MAX_NAME_LENGTH characters or fewer.",
                HostInputField.NAME,
            )
        }

        val addressError = validateAddress(address)
        if (addressError != null) {
            return HostParseResult.Invalid(addressError, HostInputField.ADDRESS)
        }

        val port = if (portText.isEmpty()) {
            null
        } else {
            val parsed = portText.toIntOrNull()
                ?: return HostParseResult.Invalid(
                    "Port must be a number from 1 to 65535.",
                    HostInputField.PORT,
                )
            if (parsed !in 1..65535) {
                return HostParseResult.Invalid(
                    "Port must be a number from 1 to 65535.",
                    HostInputField.PORT,
                )
            }
            parsed
        }

        val endpointChanged = existingHost != null && (
            !existingHost.address.equals(address, ignoreCase = true) ||
                existingHost.effectiveControlPort() != (port ?: ProtocolDefaults.CONTROL_PORT)
            )

        val host = PcHost(
            id = existingHost?.id ?: UUID.randomUUID().toString(),
            name = name,
            address = address,
            port = port,
            hostId = if (endpointChanged) null else existingHost?.hostId,
            mediaPort = existingHost?.mediaPort ?: ProtocolDefaults.MEDIA_PORT,
            certSha256 = if (endpointChanged) null else existingHost?.certSha256,
            authToken = if (endpointChanged) null else existingHost?.authToken,
            transport = existingHost?.transport ?: TransportKind.WIFI,
            bluetoothAddress = existingHost?.bluetoothAddress,
        )
        return HostParseResult.Valid(host)
    }

    private fun validateAddress(address: String): String? {
        if (address.isEmpty()) return "Enter a host name or IP address."
        if (address.length > MAX_ADDRESS_LENGTH) return "Address is too long."
        if (address.any { it.isWhitespace() || it.isISOControl() }) {
            return "The address cannot contain spaces."
        }
        if ("://" in address || address.any { it == '/' || it == '?' || it == '#' }) {
            return "Enter only a host name or IP address, not a URL."
        }

        if (address.startsWith('[') || address.endsWith(']')) {
            if (!address.startsWith('[') || !address.endsWith(']')) {
                return "Malformed IPv6 address brackets."
            }
            val inner = address.substring(1, address.length - 1)
            return if (isValidIpv6(inner)) null else "Enter a valid IPv6 address."
        }

        val colonCount = address.count { it == ':' }
        if (colonCount == 1) {
            return "Enter the port in the Port field instead of the address."
        }
        if (colonCount > 1) {
            return if (isValidIpv6(address)) null else "Enter a valid IPv6 address."
        }

        if (address.all { it.isDigit() || it == '.' }) {
            return if (isValidIpv4(address)) null else "Enter a valid IPv4 address (e.g. 192.168.1.20)."
        }

        val labels = address.split('.')
        if (labels.any { !HOSTNAME_LABEL_REGEX.matches(it) }) {
            return "Enter a valid host name or IP address."
        }
        return null
    }

    private fun isValidIpv4(address: String): Boolean {
        val octets = address.split('.')
        if (octets.size != 4) return false
        return octets.all { part ->
            part.isNotEmpty() && part.length <= 3 && (part.toIntOrNull() in 0..255)
        }
    }

    private fun isValidIpv6(address: String): Boolean {
        return address.count { it == ':' } >= 2 && IPV6_CHARS_REGEX.matches(address)
    }
}
