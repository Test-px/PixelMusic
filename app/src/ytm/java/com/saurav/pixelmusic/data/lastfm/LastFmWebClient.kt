package com.saurav.pixelmusic.data.lastfm

import com.saurav.pixelmusic.presentation.viewmodel.LastFmTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LastFmWebClient @Inject constructor(
    private val sessionStore: LastFmWebSessionStore
) {
    class LoginException(message: String) : Exception(message)
    class SessionExpiredException(
        message: String = "Your Last.fm session has expired. Please log in again in Settings."
    ) : Exception(message)

    class ParseException(message: String) : Exception(message)

    private data class LoginPageResponse(
        val url: String,
        val code: Int,
        val html: String,
        val setCookies: List<String>
    )

    companion object {
        private const val BASE_URL = "https://www.last.fm"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private const val PLACEHOLDER_IMAGE_HASH = "2a96cbd8b46e442fc41c2b86b821562f"
    }

    private fun buildClient(cookieMap: MutableMap<String, String>? = null): OkHttpClient {
        val cookieJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (!url.host.endsWith("last.fm", ignoreCase = true)) return
                val updates = buildMap {
                    cookies.forEach { cookie ->
                        put(cookie.name, cookie.value)
                    }
                }
                if (cookieMap != null) {
                    cookieMap.putAll(updates)
                } else {
                    sessionStore.updateCookies(updates)
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                if (!url.host.endsWith("last.fm", ignoreCase = true)) return emptyList()
                val source = cookieMap ?: sessionStore.getCookies()
                return source.mapNotNull { (name, value) ->
                    runCatching {
                        Cookie.Builder()
                            .domain("www.last.fm")
                            .path("/")
                            .name(name)
                            .value(value)
                            .secure()
                            .build()
                    }.getOrNull()
                }
            }
        }

        return OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val authenticatedClient: OkHttpClient by lazy { buildClient() }

    suspend fun login(usernameOrEmail: String, password: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanLogin = usernameOrEmail.trim()
            if (cleanLogin.isBlank() || password.isBlank()) {
                throw LoginException("Enter both your Last.fm username/email and password.")
            }

            val tempCookies = mutableMapOf<String, String>()
            val loginClient = buildClient(tempCookies)

            val getLoginReq = Request.Builder()
                .url("$BASE_URL/login")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Upgrade-Insecure-Requests", "1")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")
                .header("Sec-Fetch-User", "?1")
                .get()
                .build()

            val (loginFinalUrl, loginCode, loginPageHtml, setCookieHeaders) = loginClient.newCall(getLoginReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw LoginException("Could not reach Last.fm login page (HTTP ${resp.code}).")
                }
                val body = resp.body?.string().orEmpty()
                val headers = resp.headers("Set-Cookie")
                LoginPageResponse(resp.request.url.toString(), resp.code, body, headers)
            }

            // Fallback: parse csrftoken directly from Set-Cookie headers if CookieJar missed it
            setCookieHeaders.forEach { header ->
                val match = Regex("(?i)\\bcsrftoken=([^;]+)").find(header)
                val valStr = match?.groupValues?.getOrNull(1)?.trim()
                if (!valStr.isNullOrBlank() && tempCookies["csrftoken"].isNullOrBlank()) {
                    tempCookies["csrftoken"] = valStr
                }
            }

            val loginDoc = Jsoup.parse(loginPageHtml, loginFinalUrl)
            val csrfToken = loginDoc.selectFirst("input[name=csrfmiddlewaretoken]")?.attr("value")
                ?.takeIf { it.isNotBlank() }
                ?: loginDoc.selectFirst("input[name*=csrf]")?.attr("value")?.takeIf { it.isNotBlank() }
                ?: loginDoc.selectFirst("meta[name=csrf-token], meta[name=csrfmiddlewaretoken]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: Regex("""csrfmiddlewaretoken["']?\s*[:=]\s*["']([A-Za-z0-9_-]+)["']""")
                    .find(loginPageHtml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: tempCookies.entries.firstOrNull { it.key.equals("csrftoken", ignoreCase = true) }?.value
                    ?.takeIf { it.isNotBlank() }
                ?: run {
                    val title = loginDoc.title().trim().take(60)
                    val cookieKeys = tempCookies.keys.joinToString(",").ifBlank { "none" }
                    throw LoginException(
                        "Could not extract Last.fm CSRF token (HTTP $loginCode, url=$loginFinalUrl, title='$title', cookies=$cookieKeys)."
                    )
                }

            val formBody = FormBody.Builder()
                .add("csrfmiddlewaretoken", csrfToken)
                .add("username_or_email", cleanLogin)
                .add("password", password)
                .add("next", "/user/_")
                .build()

            val postLoginReq = Request.Builder()
                .url("$BASE_URL/login")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "$BASE_URL/login")
                .header("Origin", BASE_URL)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .post(formBody)
                .build()

            val (finalUrl, responseHtml, responseCode) = loginClient.newCall(postLoginReq).execute().use { resp ->
                Triple(resp.request.url.toString(), resp.body?.string().orEmpty(), resp.code)
            }

            val postDoc = Jsoup.parse(responseHtml, finalUrl)
            val errorText = postDoc.selectFirst(".alert-danger, .alert-error, .has-error .help-block")
                ?.text()
                ?.trim()
                ?.takeIf { it.isNotBlank() }

            if (errorText != null) {
                throw LoginException(errorText)
            }

            if (finalUrl.contains("/login", ignoreCase = true) ||
                postDoc.selectFirst("form[action*=/login] input[name=password]") != null
            ) {
                throw LoginException("Invalid Last.fm username/email or password.")
            }

            if (responseCode >= 400) {
                throw LoginException("Last.fm login failed (HTTP $responseCode).")
            }

            if (tempCookies["sessionid"].isNullOrBlank()) {
                throw LoginException("Last.fm login did not return a session cookie. Please try again.")
            }

            val canonicalUsername = extractUsername(finalUrl, postDoc)
                ?: fetchCanonicalUsername(loginClient)
                ?: cleanLogin.takeIf { !it.contains("@") }
                ?: throw LoginException("Logged in, but could not determine your Last.fm username.")

            sessionStore.saveSession(canonicalUsername, tempCookies)
            canonicalUsername
        }
    }

    private fun extractUsername(url: String, doc: Document): String? {
        val urlMatch = Regex("/user/([^/?#]+)").find(url)?.groupValues?.getOrNull(1)
        if (!urlMatch.isNullOrBlank() && urlMatch != "_") {
            return decodeSegment(urlMatch)
        }
        val profileHref = doc.selectFirst(
            "a.auth-dropdown-menu-item[href^=/user/], " +
                "a[data-analytics-action=UserProfile][href^=/user/], " +
                ".masthead-nav-control--profile[href^=/user/], " +
                ".auth-avatar-desktop[href^=/user/]"
        )?.attr("href")
        if (!profileHref.isNullOrBlank()) {
            val hrefMatch = Regex("/user/([^/?#]+)").find(profileHref)?.groupValues?.getOrNull(1)
            if (!hrefMatch.isNullOrBlank() && hrefMatch != "_") {
                return decodeSegment(hrefMatch)
            }
        }
        val bodyUser = doc.body().attr("data-user").trim()
        if (bodyUser.isNotBlank()) return bodyUser
        return null
    }

    private fun fetchCanonicalUsername(client: OkHttpClient): String? {
        return runCatching {
            val req = Request.Builder()
                .url("$BASE_URL/user/_")
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                val doc = Jsoup.parse(html, resp.request.url.toString())
                extractUsername(resp.request.url.toString(), doc)
            }
        }.getOrNull()
    }

    suspend fun authorizeScrobbleToken(authUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!sessionStore.hasSession()) {
                throw SessionExpiredException()
            }
            val getReq = Request.Builder()
                .url(authUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()

            val (pageUrl, html) = authenticatedClient.newCall(getReq).execute().use { resp ->
                if (resp.request.url.toString().contains("/login", ignoreCase = true)) {
                    sessionStore.markSessionExpired()
                    throw SessionExpiredException()
                }
                resp.request.url.toString() to resp.body?.string().orEmpty()
            }

            val doc = Jsoup.parse(html, pageUrl)
            val form = doc.select("form").firstOrNull { f ->
                f.selectFirst("button[name=confirm], input[name=confirm]") != null ||
                    f.attr("action").contains("/api/auth", ignoreCase = true)
            } ?: return@runCatching

            val formBuilder = FormBody.Builder()
            form.select("input[name]").forEach { input ->
                val name = input.attr("name")
                val value = input.attr("value")
                if (name.isNotBlank()) {
                    formBuilder.add(name, value)
                }
            }
            val confirmBtn = form.selectFirst("button[name=confirm], input[name=confirm]")
            if (confirmBtn != null) {
                val btnValue = confirmBtn.attr("value").ifBlank { "1" }
                formBuilder.add("confirm", btnValue)
            }

            val actionAttr = form.attr("action").trim()
            val postUrl = when {
                actionAttr.startsWith("http") -> actionAttr
                actionAttr.startsWith("/") -> "$BASE_URL$actionAttr"
                else -> pageUrl
            }

            val postReq = Request.Builder()
                .url(postUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", pageUrl)
                .header("Origin", BASE_URL)
                .header("Accept-Language", "en-US,en;q=0.9")
                .post(formBuilder.build())
                .build()

            authenticatedClient.newCall(postReq).execute().close()
        }
    }

    fun logout() {
        sessionStore.clear()
    }

    private fun mapPeriodToDatePreset(period: String): String = when (period.lowercase()) {
        "7day" -> "LAST_7_DAYS"
        "1month" -> "LAST_30_DAYS"
        "3month" -> "LAST_90_DAYS"
        "6month" -> "LAST_180_DAYS"
        "12month" -> "LAST_365_DAYS"
        else -> "ALL"
    }

    private fun fetchDocument(url: String, requireAuth: Boolean): Document {
        if (requireAuth && !sessionStore.hasSession()) {
            throw SessionExpiredException()
        }

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()

        val (finalUrl, code, html) = authenticatedClient.newCall(req).execute().use { resp ->
            Triple(resp.request.url.toString(), resp.code, resp.body?.string().orEmpty())
        }

        if (requireAuth && (code == 401 || code == 403 || finalUrl.contains("/login", ignoreCase = true))) {
            sessionStore.markSessionExpired()
            throw SessionExpiredException()
        }

        if (code == 404) {
            return Jsoup.parse("", finalUrl)
        }

        if (code >= 400) {
            throw ParseException("Last.fm returned HTTP $code while loading page.")
        }

        val doc = Jsoup.parse(html, finalUrl)

        if (requireAuth) {
            val hasLoginForm = doc.selectFirst("form[action*=/login] input[name=password]") != null
            val hasLoggedOutNav = doc.selectFirst("a.site-auth-control[href^=/login], a[href^=/login].auth-link") != null &&
                doc.selectFirst("a.auth-dropdown-menu-item[href^=/user/], .auth-avatar-desktop") == null
            if (hasLoginForm || hasLoggedOutNav) {
                sessionStore.markSessionExpired()
                throw SessionExpiredException()
            }
        }

        return doc
    }

    suspend fun getRecentTracks(username: String, limit: Int = 50, page: Int = 1): Result<List<LastFmTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val user = username.trim()
                val doc = fetchDocument("$BASE_URL/user/${encodeSegment(user)}/library?page=$page", requireAuth = true)
                parseChartlistTracks(doc, fallbackArtist = null, contextLabel = "recent tracks").take(limit)
            }
        }

    suspend fun getTopTracks(
        username: String,
        period: String = "overall",
        limit: Int = 50,
        page: Int = 1
    ): Result<List<LastFmTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            val user = username.trim()
            val preset = mapPeriodToDatePreset(period)
            val doc = fetchDocument(
                "$BASE_URL/user/${encodeSegment(user)}/library/tracks?date_preset=$preset&page=$page",
                requireAuth = true
            )
            parseChartlistTracks(doc, fallbackArtist = null, contextLabel = "top tracks").take(limit)
        }
    }

    suspend fun getTopArtists(
        username: String,
        period: String = "overall",
        limit: Int = 30,
        page: Int = 1
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val user = username.trim()
            val preset = mapPeriodToDatePreset(period)
            val doc = fetchDocument(
                "$BASE_URL/user/${encodeSegment(user)}/library/artists?date_preset=$preset&page=$page",
                requireAuth = true
            )
            parseChartlistNames(doc, contextLabel = "top artists").take(limit)
        }
    }

    suspend fun getTopTags(username: String, limit: Int = 15): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val user = username.trim()
                val doc = fetchDocument("$BASE_URL/user/${encodeSegment(user)}/tags", requireAuth = true)
                val tags = doc.select(
                    ".tags-list a[href^=/tag/], .tag-list a[href^=/tag/], .user-tags a[href^=/tag/], main a[href^=/tag/]"
                ).mapNotNull { el ->
                    el.text().trim().takeIf { it.isNotBlank() }
                }.distinct()
                tags.take(limit)
            }
        }

    suspend fun getLovedTracks(username: String, limit: Int = 50, page: Int = 1): Result<List<LastFmTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val user = username.trim()
                val doc = fetchDocument("$BASE_URL/user/${encodeSegment(user)}/loved?page=$page", requireAuth = true)
                parseChartlistTracks(doc, fallbackArtist = null, contextLabel = "loved tracks").take(limit)
            }
        }

    suspend fun getSimilarArtists(artist: String, limit: Int = 20): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = fetchDocument(
                    "$BASE_URL/music/${encodeLastFmPath(artist)}/+similar",
                    requireAuth = false
                )
                val artists = doc.select(
                    ".similar-artists-item-name a, .big-artist-list-title a, h3.big-artist-list-title a, .grid-items-item-main-text a"
                ).mapNotNull { el ->
                    el.text().trim().takeIf { it.isNotBlank() }
                }.distinct()
                artists.take(limit)
            }
        }

    suspend fun getSimilarTracks(artist: String, track: String, limit: Int = 30): Result<List<LastFmTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = fetchDocument(
                    "$BASE_URL/music/${encodeLastFmPath(artist)}/_/${encodeLastFmPath(track)}/+similar",
                    requireAuth = false
                )
                val chartlist = parseChartlistTracks(doc, fallbackArtist = null, contextLabel = "similar tracks", allowEmpty = true)
                if (chartlist.isNotEmpty()) {
                    return@runCatching chartlist.take(limit)
                }
                val itemTracks = doc.select("li.track-similar-tracks-item, .similar-tracks-item").mapNotNull { row ->
                    val name = row.selectFirst(".track-similar-tracks-item-name a, .similar-tracks-item-name a")?.text()?.trim()
                        ?: return@mapNotNull null
                    val art = row.selectFirst(".track-similar-tracks-item-artist a, .similar-tracks-item-artist a")?.text()?.trim()
                        .orEmpty()
                    val img = extractImageUrl(row.selectFirst("img")?.attr("src"))
                    LastFmTrack(name = name, artist = art, imageUrl = img)
                }
                itemTracks.take(limit)
            }
        }

    suspend fun searchTracks(track: String, artist: String = "", limit: Int = 15): Result<List<LastFmTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val q = if (artist.isNotBlank()) "$artist $track" else track
                val doc = fetchDocument("$BASE_URL/search/tracks?q=${encodeQuery(q)}", requireAuth = false)
                parseChartlistTracks(doc, fallbackArtist = null, contextLabel = "track search", allowEmpty = true).take(limit)
            }
        }

    suspend fun searchArtists(artist: String, limit: Int = 15): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = fetchDocument("$BASE_URL/search/artists?q=${encodeQuery(artist)}", requireAuth = false)
                val artists = doc.select(
                    ".artist-result-heading a, h4.artist-result-heading a, .big-artist-list-title a, .grid-items-item-main-text a"
                ).mapNotNull { el ->
                    el.text().trim().takeIf { it.isNotBlank() }
                }.distinct()
                artists.take(limit)
            }
        }

    suspend fun getTagTopTracks(tag: String, limit: Int = 50, page: Int = 1): Result<List<LastFmTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = fetchDocument(
                    "$BASE_URL/tag/${encodeLastFmPath(tag)}/tracks?page=$page",
                    requireAuth = false
                )
                parseChartlistTracks(doc, fallbackArtist = null, contextLabel = "tag top tracks", allowEmpty = true).take(limit)
            }
        }

    suspend fun getArtistTopTracks(artist: String, limit: Int = 20, page: Int = 1): Result<List<LastFmTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = fetchDocument(
                    "$BASE_URL/music/${encodeLastFmPath(artist)}/+tracks?page=$page",
                    requireAuth = false
                )
                parseChartlistTracks(doc, fallbackArtist = artist, contextLabel = "artist top tracks", allowEmpty = true).take(limit)
            }
        }

    private fun parseChartlistTracks(
        doc: Document,
        fallbackArtist: String?,
        contextLabel: String,
        allowEmpty: Boolean = true
    ): List<LastFmTrack> {
        val rows = doc.select("tr.chartlist-row, .chartlist-row")
        if (rows.isEmpty()) {
            val bodyText = doc.body().text()
            val isExpectedEmpty = bodyText.contains("hasn't scrobbled", ignoreCase = true) ||
                bodyText.contains("No tracks", ignoreCase = true) ||
                bodyText.contains("no results", ignoreCase = true) ||
                doc.selectFirst("main, .page-content, #mantle_skin") != null
            if (!allowEmpty && !isExpectedEmpty) {
                throw ParseException("Could not parse Last.fm $contextLabel page.")
            }
            return emptyList()
        }

        val tracks = mutableListOf<LastFmTrack>()
        for (row in rows) {
            val name = row.selectFirst("td.chartlist-name a, .chartlist-name a")?.text()?.trim()
            if (name.isNullOrBlank()) continue
            val artist = row.selectFirst("td.chartlist-artist a, .chartlist-artist a")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: fallbackArtist.orEmpty()
            if (artist.isBlank()) continue
            val img = extractImageUrl(row.selectFirst("td.chartlist-image img, .chartlist-image img, img")?.attr("src"))
            tracks.add(LastFmTrack(name = name, artist = artist, imageUrl = img))
        }
        return tracks
    }

    private fun parseChartlistNames(doc: Document, contextLabel: String): List<String> {
        val rows = doc.select("tr.chartlist-row, .chartlist-row")
        if (rows.isEmpty()) {
            val hasMain = doc.selectFirst("main, .page-content, #mantle_skin") != null
            if (!hasMain && doc.body().text().isBlank()) {
                throw ParseException("Could not parse Last.fm $contextLabel page.")
            }
            return emptyList()
        }
        return rows.mapNotNull { row ->
            row.selectFirst("td.chartlist-name a, .chartlist-name a")?.text()?.trim()?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    private fun extractImageUrl(raw: String?): String {
        val src = raw?.trim().orEmpty()
        if (src.isBlank() || src.contains(PLACEHOLDER_IMAGE_HASH)) return ""
        return src
    }

    private fun encodeSegment(value: String): String =
        URLEncoder.encode(value.trim(), "UTF-8").replace("+", "%20")

    private fun encodeLastFmPath(value: String): String =
        URLEncoder.encode(value.trim(), "UTF-8")

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value.trim(), "UTF-8")

    private fun decodeSegment(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
