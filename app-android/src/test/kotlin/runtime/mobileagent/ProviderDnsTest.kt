// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ProviderDnsTest {
    private val ipv4 = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val ipv6 = InetAddress.getByAddress(ByteArray(16).apply { this[15] = 1 })
    private val other = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
    private val calls = mutableListOf<String>()

    private fun resolver(vararg addresses: InetAddress) = ProviderDns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            calls.add(hostname)
            return addresses.toList()
        }
    })

    @Test fun absoluteLocalhostKeepsOnlyLoopbackAddressesInPlatformOrder() {
        val dns = resolver(ipv6, other, ipv4)
        for (name in listOf("localhost.", "LOCALHOST.")) {
            assertEquals(listOf(ipv6, ipv4), dns.lookup(name))
        }
        assertEquals(listOf("localhost", "localhost"), calls)
    }

    @Test fun aNonLoopbackAnswerDoesNotFallThroughToAnotherLookup() {
        assertThrows(UnknownHostException::class.java) { resolver(other).lookup("localhost.") }
        assertEquals(listOf("localhost"), calls)
    }

    @Test fun otherProvidersAndUnqualifiedNamesRetainTheOriginalResolver() {
        val names = listOf("example.invalid.", "localhost", "my.localhost.", "localhost..",
            "localhost.example.invalid", "127.0.0.1", "::1")
        for (name in names) assertEquals(listOf(other), resolver(other).lookup(name))
        assertEquals(names, calls)
    }
}
