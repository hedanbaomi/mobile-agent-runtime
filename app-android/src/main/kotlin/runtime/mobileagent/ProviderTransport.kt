// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import okhttp3.Dns
import runtime.mobileagent.provider.ProviderHttpResponseException

/** Android can resolve localhost from the hosts table while the absolute spelling fails offline.
 * Use the platform's loopback order and retain the original URL for Host, TLS and credentials.
 */
internal class ProviderDns(private val system: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname.lowercase(Locale.ROOT) != "localhost.") return system.lookup(hostname)
        return system.lookup("localhost").filter { it.isLoopbackAddress }
            .ifEmpty { throw UnknownHostException("No loopback address for localhost") }
    }
}

/** Shared production transport for Chat, Vision, Embedding and provider probes. */
internal fun createProviderHttpClient(timeoutMillis: Long = 180_000): HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    engine {
        config {
            dns(ProviderDns())
            // A proxy redirect must never move credentials/content to another destination.
            followRedirects(false)
            followSslRedirects(false)
            retryOnConnectionFailure(false)
            addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.code == 503) {
                    response.close()
                    throw ProviderHttpResponseException(503)
                }
                response
            }
        }
    }
    install(HttpTimeout) {
        requestTimeoutMillis = timeoutMillis
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = timeoutMillis
    }
}
