package com.saurav.pixelmusic.data.network

import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class AppProxyType(val label: String) {
    NONE("Off (Direct)"),
    HTTP("HTTP / HTTPS"),
    SOCKS("SOCKS5");

    companion object {
        fun fromName(name: String?): AppProxyType =
            entries.firstOrNull { it.name == name } ?: NONE
    }
}

data class NetworkProxySettings(
    val dohEnabled: Boolean = true,
    val proxyType: AppProxyType = AppProxyType.NONE,
    val proxyHost: String = "",
    val proxyPort: Int = 8080,
    val proxyUsername: String = "",
    val proxyPassword: String = ""
) {
    val isProxyActive: Boolean
        get() = proxyType != AppProxyType.NONE && proxyHost.isNotBlank() && proxyPort in 1..65535
}

object NetworkProxyConfig {
    private const val DOH_CACHE_TTL_MS = 5 * 60 * 1000L
    private val dohCache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

    @Volatile
    var settings: NetworkProxySettings = NetworkProxySettings()

    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .fastFallback(true)
            .build()
    }

    private val cloudflareDns: DnsOverHttps? by lazy {
        runCatching {
            val ips = listOf("1.1.1.1", "1.0.0.1").mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
            DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                .bootstrapDnsHosts(ips)
                .includeIPv6(false)
                .build()
        }.getOrNull()
    }

    private val googleDns: DnsOverHttps? by lazy {
        runCatching {
            val ips = listOf("8.8.8.8", "8.8.4.4").mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
            DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url("https://dns.google/dns-query".toHttpUrl())
                .bootstrapDnsHosts(ips)
                .includeIPv6(false)
                .build()
        }.getOrNull()
    }

    val smartDns: Dns = Dns { hostname ->
        if (isIpLiteral(hostname) || isLocalHost(hostname)) {
            return@Dns Dns.SYSTEM.lookup(hostname)
        }

        if (settings.dohEnabled) {
            val now = System.currentTimeMillis()
            val cached = dohCache[hostname]
            if (cached != null && now < cached.first && cached.second.isNotEmpty()) {
                return@Dns cached.second
            }

            val dohResolved = runCatching { cloudflareDns?.lookup(hostname).orEmpty() }
                .getOrElse { emptyList() }
                .ifEmpty {
                    runCatching { googleDns?.lookup(hostname).orEmpty() }.getOrElse { emptyList() }
                }
                .sortedBy { it is Inet6Address }

            if (dohResolved.isNotEmpty()) {
                dohCache[hostname] = (now + DOH_CACHE_TTL_MS) to dohResolved
                return@Dns dohResolved
            }
        }

        Dns.SYSTEM.lookup(hostname).sortedBy { it is Inet6Address }
    }

    val proxySelector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host.orEmpty()
            if (isLocalHost(host)) {
                return listOf(Proxy.NO_PROXY)
            }
            val current = settings
            if (!current.isProxyActive) {
                return listOf(Proxy.NO_PROXY)
            }
            val javaType = when (current.proxyType) {
                AppProxyType.HTTP -> Proxy.Type.HTTP
                AppProxyType.SOCKS -> Proxy.Type.SOCKS
                AppProxyType.NONE -> return listOf(Proxy.NO_PROXY)
            }
            return listOf(Proxy(javaType, InetSocketAddress.createUnresolved(current.proxyHost.trim(), current.proxyPort)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            // Let OkHttp handle fallback / retry
        }
    }

    val proxyAuthenticator: Authenticator = Authenticator { _, response ->
        val current = settings
        if (!current.isProxyActive || current.proxyUsername.isBlank()) {
            return@Authenticator null
        }
        if (response.request.header("Proxy-Authorization") != null) {
            return@Authenticator null
        }
        val credential = Credentials.basic(current.proxyUsername.trim(), current.proxyPassword)
        response.request.newBuilder()
            .header("Proxy-Authorization", credential)
            .build()
    }

    fun currentJavaProxy(): Proxy? {
        val current = settings
        if (!current.isProxyActive) return null
        val javaType = when (current.proxyType) {
            AppProxyType.HTTP -> Proxy.Type.HTTP
            AppProxyType.SOCKS -> Proxy.Type.SOCKS
            AppProxyType.NONE -> return null
        }
        return Proxy(javaType, InetSocketAddress(current.proxyHost.trim(), current.proxyPort))
    }

    fun applyTo(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder
            .dns(smartDns)
            .proxySelector(proxySelector)
            .proxyAuthenticator(proxyAuthenticator)

    private fun isLocalHost(host: String): Boolean {
        val lower = host.lowercase()
        return lower == "localhost" ||
            lower == "127.0.0.1" ||
            lower == "::1" ||
            lower.endsWith(".local")
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.isBlank()) return false
        return runCatching {
            val addr = InetAddress.getByName(host)
            addr is Inet4Address || addr is Inet6Address
        }.getOrDefault(false) && host.all { it.isDigit() || it == '.' || it == ':' }
    }
}
