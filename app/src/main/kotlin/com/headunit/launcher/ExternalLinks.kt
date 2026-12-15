package com.headunit.launcher

import android.content.Intent
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** A destination handed over by another app: exact coordinates, or text to search for. */
/** [addStop]: asked for as a stop on the way ("add a stop at …"), rather than as where to go instead. */
class SharedTarget(val pos: LL?, val name: String, val query: String?, val addStop: Boolean = false, val ftid: String? = null, val address: String? = null)

/**
 * Reads destinations shared from other apps: geo: links, google.navigation: links, Google Maps web links
 * (including short maps.app.goo.gl links, which are followed to the full address) and plain shared text.
 */
object ExternalLinks {
    private val coordRe = Regex("(-?\\d{1,2}\\.\\d{3,})\\s*,\\s*(-?\\d{1,3}\\.\\d{3,})")
    private val placeRe = Regex("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)")
    private val atRe = Regex("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)")
    private val urlRe = Regex("https?://\\S+")

    // Google Maps' FTID identifies a feature, but is not a Places API place_id.
    // Keep it separate from coordinates: never derive lat/lng from the hexadecimal ID.
    private val ftidRe = Regex("""!1s(0x[0-9a-fA-F]+:0x[0-9a-fA-F]+)""")

    /** Extracts the Google Maps feature identifier (FTID), not a Places API place_id. */
    internal fun ftidFromUrl(value: String): String? {
        val decoded = try { URLDecoder.decode(value, "UTF-8") } catch (_: Exception) { value }
        return ftidRe.find(decoded)?.groupValues?.getOrNull(1)
    }

    /**
     * Diagnostic-only inspection of the Google Maps HTML response.
     * The response is deliberately NOT used to set a destination: until a coordinate pair can
     * be tied unambiguously to this FTID, selecting one could send the driver to the wrong place.
     * Called from the existing Dispatchers.IO share handler.
     */
    private fun inspectGoogleMapsHtml(url: String, ftid: String): String {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "ja-JP,ja;q=0.9,en;q=0.5")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val bytes = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (total < 1_048_576) {
                    val n = input.read(buffer, 0, minOf(buffer.size, 1_048_576 - total))
                    if (n <= 0) break
                    out.write(buffer, 0, n)
                    total += n
                }
                out.toByteArray()
            } ?: ByteArray(0)
            val body = String(bytes, Charsets.UTF_8)
            val ftidIndex = body.indexOf(ftid, ignoreCase = true)
            val nearbyStart = if (ftidIndex >= 0) (ftidIndex - 30_000).coerceAtLeast(0) else 0
            val nearbyEnd = if (ftidIndex >= 0) (ftidIndex + ftid.length + 30_000).coerceAtMost(body.length) else 0
            val nearby = if (ftidIndex >= 0) body.substring(nearbyStart, nearbyEnd) else ""
            // Google Maps may serialize coordinates as ordinary numeric arrays rather than !3d/!4d.
            // This is diagnostic only; proximity in HTML does not prove association with the FTID.
            val numericPairRe = Regex("""(-?\\d{1,2}\\.\\d{5,})[,\\s]+(-?\\d{1,3}\\.\\d{5,})""")
            val nearbyPairs = numericPairRe.findAll(nearby).mapNotNull { match ->
                val lat = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                val lng = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
                if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
                "${"%.6f".format(java.util.Locale.US, lat)},${"%.6f".format(java.util.Locale.US, lng)}"
            }.distinct().take(20).toList()
            val hasFtid = ftidIndex >= 0
            "ftidHtml status=$status type=${connection.contentType.orEmpty().take(80)} bytes=${bytes.size} truncated=${bytes.size >= 1_048_576} ftidInHtml=$hasFtid ftidIndex=$ftidIndex nearbyChars=${nearby.length} nearbyNumericPairs=${nearbyPairs.size} nearbyCoords=${nearbyPairs.joinToString(";")} placeCoordPairs=${placeRe.findAll(body).count()} marker3d=${Regex("!3d").findAll(body).count()} marker4d=${Regex("!4d").findAll(body).count()}"
        } catch (e: Exception) {
            "ftidHtml error=${e.javaClass.simpleName}"
        } finally {
            try { connection?.disconnect() } catch (_: Exception) { }
        }
    }

    /**
     * Resolve an FTID through Google's own Maps URL handler.
     * Try HEAD first, then GET; only accept an exact !3d/!4d pin coordinate in the final URL.
     * The viewport (@lat,lng) and coordinates merely found in HTML are never accepted here.
     */
    private fun resolveFtidRedirect(ftid: String): Pair<LL?, String> {
        val target = "https://www.google.com/maps?ftid=$ftid"
        val attempts = mutableListOf<String>()
        for (method in listOf("HEAD", "GET")) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(target).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    requestMethod = method
                    connectTimeout = 5000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    setRequestProperty("Accept-Language", "ja-JP,ja;q=0.9,en;q=0.5")
                }
                val status = connection.responseCode
                val finalUrl = connection.url.toString()
                val decodedFinal = try { URLDecoder.decode(finalUrl, "UTF-8") } catch (_: Exception) { finalUrl }
                val pin = placeRe.find(decodedFinal)?.let { m ->
                    val lat = m.groupValues[1].toDoubleOrNull()
                    val lng = m.groupValues[2].toDoubleOrNull()
                    if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)) LL(lat, lng) else null
                }
                attempts += "$method status=$status finalHost=${hostOf(finalUrl)} pin=${pin != null} finalUrl=${debugUrl(finalUrl)}"
                if (pin != null) return pin to "ftidRedirect ${attempts.joinToString(" | ")}"
            } catch (e: Exception) {
                attempts += "$method error=${e.javaClass.simpleName}"
            } finally {
                try { connection?.disconnect() } catch (_: Exception) { }
            }
        }
        return null to "ftidRedirect ${attempts.joinToString(" | ")}"
    }

    /**
     * The second 64-bit half of a Maps FTID is also its decimal CID.
     * Probe the legacy cid deep link as a separate route; it may resolve differently from ?ftid=.
     */
    private fun resolveCidRedirect(ftid: String): Pair<LL?, String> {
        val hexCid = ftid.substringAfter(':', "")
        val cid = try { hexCid.removePrefix("0x").toULong(16).toString() } catch (_: Exception) { return null to "cidRedirect invalidCid" }
        val target = "https://www.google.com/maps?cid=$cid"
        val attempts = mutableListOf<String>()
        for (method in listOf("HEAD", "GET")) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(target).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    requestMethod = method
                    connectTimeout = 5000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    setRequestProperty("Accept-Language", "ja-JP,ja;q=0.9,en;q=0.5")
                }
                val status = connection.responseCode
                val finalUrl = connection.url.toString()
                val decodedFinal = try { URLDecoder.decode(finalUrl, "UTF-8") } catch (_: Exception) { finalUrl }
                val pin = placeRe.find(decodedFinal)?.let { m ->
                    val lat = m.groupValues[1].toDoubleOrNull()
                    val lng = m.groupValues[2].toDoubleOrNull()
                    if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)) LL(lat, lng) else null
                }
                attempts += "$method status=$status finalHost=${hostOf(finalUrl)} pin=${pin != null} finalUrl=${debugUrl(finalUrl)}"
                if (pin != null) return pin to "cidRedirect cid=$cid ${attempts.joinToString(" | ")}"
            } catch (e: Exception) {
                attempts += "$method error=${e.javaClass.simpleName}"
            } finally {
                try { connection?.disconnect() } catch (_: Exception) { }
            }
        }
        return null to "cidRedirect cid=$cid ${attempts.joinToString(" | ")}"
    }

    /**
     * Collect textual and URI carriers because Android share targets may use EXTRA_TEXT,
     * ClipData, Intent.data, or EXTRA_STREAM.
     */
    fun textOf(i: Intent?): String? {
        if (i == null) return null
        val parts = linkedSetOf<String>()
        fun add(value: CharSequence?) {
            value?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
        }
        when (i.action) {
            Intent.ACTION_VIEW, "android.intent.action.NAVIGATE", "androidx.car.app.action.NAVIGATE" -> add(i.dataString)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                add(i.getCharSequenceExtra(Intent.EXTRA_SUBJECT))
                add(i.getCharSequenceExtra(Intent.EXTRA_TEXT))
                add(i.getCharSequenceExtra(Intent.EXTRA_HTML_TEXT))
                add(i.dataString)
                i.clipData?.let { clip ->
                    for (index in 0 until clip.itemCount) {
                        val item = clip.getItemAt(index)
                        add(item.text)
                        add(item.htmlText)
                        item.uri?.toString()?.let { add(it) }
                    }
                }
                when (val stream = i.extras?.get(Intent.EXTRA_STREAM)) {
                    is android.net.Uri -> add(stream.toString())
                    is ArrayList<*> -> stream.filterIsInstance<android.net.Uri>().forEach { add(it.toString()) }
                }
            }
            else -> add(i.dataString)
        }
        return parts.joinToString("\n").ifBlank { null }
    }

    /** Payload carrier metadata for diagnostics; payload contents are not logged here. */
    fun sourceSummary(i: Intent?): String {
        if (i == null) return "intent=none"
        val sources = mutableListOf<String>()
        if (!i.dataString.isNullOrBlank()) sources += "data"
        if (!i.getCharSequenceExtra(Intent.EXTRA_SUBJECT).isNullOrEmpty()) sources += "subject"
        if (!i.getCharSequenceExtra(Intent.EXTRA_TEXT).isNullOrEmpty()) sources += "extraText"
        if (!i.getCharSequenceExtra(Intent.EXTRA_HTML_TEXT).isNullOrEmpty()) sources += "htmlText"
        i.clipData?.let { clip -> if (clip.itemCount > 0) sources += "clip(${clip.itemCount})" }
        val stream = i.extras?.get(Intent.EXTRA_STREAM)
        if (stream != null) sources += "stream(${if (stream is ArrayList<*>) stream.size else 1})"
        return sources.joinToString(",").ifBlank { "noPayloadCarrier" }
    }

    private fun dec(s: String) = try { URLDecoder.decode(s, "UTF-8") } catch (e: Exception) { s }

    private fun param(u: String, name: String): String? {
        val q = u.substringAfter('?', "").substringBefore('#')
        for (part in q.split('&')) {
            val k = part.substringBefore('=')
            if (k.equals(name, true)) return dec(part.substringAfter('=', "")).ifBlank { null }
        }
        return null
    }

    private fun ll(s: String?): LL? {
        val m = coordRe.find(s ?: return null) ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val b = m.groupValues[2].toDoubleOrNull() ?: return null
        if (a !in -90.0..90.0 || b !in -180.0..180.0 || (a == 0.0 && b == 0.0)) return null
        return LL(a, b)
    }

    /** Follows Google Maps short-link redirects (blocking; called from Dispatchers.IO). */
    private fun expand(url: String): String {
        var u = url
        repeat(5) {
            val host = try { URL(u).host.lowercase() } catch (e: Exception) { return u }
            val isGoogleShortHost = host == "goo.gl" || host.endsWith(".goo.gl") || host == "g.co"
            if (!isGoogleShortHost) return u
            val c = try { URL(u).openConnection() as HttpURLConnection } catch (e: Exception) { return u }
            try {
                c.instanceFollowRedirects = false
                c.requestMethod = "GET"
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) HorizonNav/1.0")
                c.setRequestProperty("Range", "bytes=0-0")
                val status = c.responseCode
                if (status !in listOf(301, 302, 303, 307, 308)) return u
                val loc = c.getHeaderField("Location")?.takeIf { it.isNotBlank() } ?: return u
                u = try { URL(URL(u), loc).toString() } catch (e: Exception) { return u }
            } catch (e: Exception) {
                return u
            } finally {
                try { c.disconnect() } catch (_: Exception) { }
            }
        }
        return u
    }

    private fun hostOf(value: String): String = try { URL(value).host.lowercase().take(100) } catch (_: Exception) { "invalid" }

    /** Keeps the expanded URL inspectable in diagnostics while redacting credential-like query parameters. */
    private fun debugUrl(value: String): String = value
        .replace(Regex("(?i)([?&](?:api[_-]?key|key|access[_-]?token|token|password|passwd|secret|authorization|auth)=)[^&#]*")) { "${it.groupValues[1]}[REDACTED]" }
        .take(3000)

    /** Safe URL diagnostics: host and coordinate-carrier types only; never logs the URL or shared text. */
    private fun urlDiagnostic(original: String, expanded: String): String {
        val rawHost = hostOf(original)
        val finalHost = hostOf(expanded)
        val decoded = try { URLDecoder.decode(expanded, "UTF-8") } catch (_: Exception) { expanded }
        val queryKeys = try {
            URL(expanded).query.orEmpty().split('&').map { it.substringBefore('=').lowercase() }
                .filter { it.matches(Regex("[a-z0-9_]{1,30}")) }.distinct().take(20)
        } catch (_: Exception) { emptyList() }
        val pathKind = try {
            val path = URL(expanded).path.lowercase()
            when {
                path.startsWith("/maps/place/") -> "maps-place"
                path.startsWith("/maps/search/") -> "maps-search"
                path.startsWith("/maps/") -> "maps-other"
                else -> "other"
            }
        } catch (_: Exception) { "invalid" }
        val carriers = buildList {
            if (placeRe.containsMatchIn(expanded)) add("place3d4d")
            if (placeRe.containsMatchIn(decoded)) add("decodedPlace3d4d")
            if (decoded.contains("!3d")) add("marker3d")
            if (decoded.contains("!4d")) add("marker4d")
            if (param(expanded, "geocode") != null) add("geocode")
            if (param(expanded, "daddr") != null) add("daddr")
            if (param(expanded, "destination") != null) add("destination")
            if (param(expanded, "q") != null) add("q")
            if (param(expanded, "query") != null) add("query")
            if (atRe.containsMatchIn(decoded)) add("viewportAt")
            if (param(expanded, "ll") != null) add("viewportLl")
            if (param(expanded, "center") != null) add("viewportCenter")
        }
        val coordType = when {
            placeRe.find(decoded)?.let { m -> ll("${m.groupValues[1]},${m.groupValues[2]}") } != null -> "place3d4d"
            listOf("geocode", "daddr", "destination", "q", "query").firstNotNullOfOrNull { k -> param(expanded, k)?.let(::ll)?.let { k } } != null ->
                listOf("geocode", "daddr", "destination", "q", "query").firstNotNullOfOrNull { k -> param(expanded, k)?.let(::ll)?.let { k } }!!
            else -> "none"
        }
        return "url rawHost=$rawHost finalHost=$finalHost expanded=${rawHost != finalHost} path=$pathKind queryKeys=${queryKeys.joinToString(",").ifBlank { "none" }} carriers=${carriers.joinToString(",").ifBlank { "none" }} coord=$coordType"
    }

    /** Works out where to go (blocking: may follow a short link over the network). */
    fun parse(raw: String, onDiagnostic: ((String) -> Unit)? = null): SharedTarget? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val lower = text.lowercase()
        if (lower.startsWith("geo:")) {
            val q = param(text, "q")
            val label = q?.let { Regex("\\(([^)]*)\\)").find(it)?.groupValues?.get(1) }.orEmpty()
            // Gemini / Google Assistant: intent=add_a_stop is "add a stop at …" (the next stop, keeping where you're going);
            // without it (or intent=navigation) the place is the new destination
            val stop = param(text, "intent").equals("add_a_stop", true)
            val qp = ll(q)
            if (qp != null) return SharedTarget(qp, label.ifBlank { "Shared location" }, null, stop)
            if (!q.isNullOrBlank()) return SharedTarget(null, q, q.replace(Regex("\\([^)]*\\)"), "").trim(), stop)
            val p = ll(text.removePrefix("geo:").substringBefore('?'))
            return if (p != null) SharedTarget(p, "Shared location", null, stop) else null
        }
        if (lower.startsWith("google.navigation:")) {
            val q = param(text.replaceFirst(":", ":?"), "q") ?: text.substringAfter(':').substringAfter("q=").substringBefore('&').let { dec(it) }
            val p = ll(q)
            return if (p != null) SharedTarget(p, "Shared location", null) else if (q.isNotBlank()) SharedTarget(null, q, q) else null
        }
        // a link (on its own, or inside shared text such as "Place name\nAddress\nhttps://maps.app.goo.gl/…")
        val link = urlRe.find(text)?.value
        if (link == null) onDiagnostic?.invoke("url=none")
        val before = if (link != null) text.substringBefore(link).trim().lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty() else ""
        if (link != null) {
            val u = try { expand(link) } catch (e: Exception) { link }
            onDiagnostic?.invoke(urlDiagnostic(link, u))
            onDiagnostic?.invoke("expandedUrl=${debugUrl(u)}")
            val urlPlaceText = Regex("/place/([^/@]+)").find(u)?.groupValues?.get(1)?.let { dec(it).replace('+', ' ') }.orEmpty()
            // Google Maps may embed postcode, full address and POI name together in the /place/ path.
            // Split that path before using it as the displayed place name.
            val urlPostcodeMatch = Regex("〒?\\s*\\d{3}-?\\d{4}").find(urlPlaceText)
            val urlPostal = urlPostcodeMatch?.value?.replace(Regex("\\s+"), "")
            val urlAfterPostcode = urlPostcodeMatch?.let { urlPlaceText.substring(it.range.last + 1).trim() }.orEmpty()
            val addressSeparators = "[-‐‑‒–—−ー－]"
            val japaneseDigits = "[0-9０-９]"
            val urlChomePattern = Regex("^(.*?" + japaneseDigits + "+丁目\\s*" + japaneseDigits + "+(?:" + addressSeparators + "\\s*" + japaneseDigits + "+)?)")
            val urlGeneralAddressPattern = Regex("^(.*?" + japaneseDigits + "+(?:番地?の?" + japaneseDigits + "+)?(?:" + addressSeparators + "\\s*" + japaneseDigits + "+)?)")
            val urlAddressTail = (urlChomePattern.find(urlAfterPostcode) ?: urlGeneralAddressPattern.find(urlAfterPostcode))
                ?.groupValues?.get(1)?.trim().orEmpty()
            val urlAddress = if (!urlPostal.isNullOrBlank() && urlAddressTail.length >= 4) "$urlPostal $urlAddressTail" else null
            val urlPlaceName = urlAfterPostcode.removePrefix(urlAddressTail).trim().trim(',', '、')
            val name = (urlPlaceName.takeIf { urlAddress != null && it.isNotBlank() } ?: urlPlaceText).ifBlank { before }
            // Google Maps often shares the short URL first, then the postcode/address/name.
            // Read the text on BOTH sides of the URL; using substringBefore(link) loses this address.
            val sharedLines = text.replace(link, "").lines().map { it.trim().trim(' ', ',', '、') }.filter { it.isNotEmpty() }
            val postcodeIndex = sharedLines.indexOfFirst { Regex("^(〒?\\s*\\d{3}-?\\d{4}|\\d{3}-?\\d{4})$").matches(it) }
            val sharedPostcode = if (postcodeIndex >= 0) sharedLines.getOrNull(postcodeIndex)?.takeIf { it.isNotBlank() } else null
            val sharedAddressLine = if (postcodeIndex >= 0) sharedLines.getOrNull(postcodeIndex + 1)?.takeIf { it.length >= 4 } else null
            val sharedAddress = urlAddress ?: listOfNotNull(sharedPostcode, sharedAddressLine).joinToString(" ").ifBlank { null }
            val sharedName = (if (postcodeIndex >= 0) sharedLines.getOrNull(postcodeIndex + 2)?.takeIf { it.length >= 2 } else null)
                ?: urlPlaceName.takeIf { urlAddress != null && it.isNotBlank() }
            // Prefer the exact point Google Maps shared, even when it also supplies a postal
            // address. Re-geocoding an abbreviated address can select a different parcel each time.
            placeRe.find(u)?.let { m ->
                return SharedTarget(LL(m.groupValues[1].toDouble(), m.groupValues[2].toDouble()), sharedName ?: name.ifBlank { "Shared location" }, null, address = sharedAddress)
            }
            // Some Google Maps URLs carry their destination coordinates in query parameters.
            // Inspect every coordinate-capable parameter before accepting any text parameter.
            var textFallback: String? = null
            // geocode is used by some Google Maps URL variants; it may be percent-encoded (param() decodes it).
            // Prefer it before text-oriented query parameters so the exact shared coordinate wins.
            for (k in listOf("geocode", "daddr", "destination", "q", "query")) {
                val v = param(u, k) ?: continue
                val p = ll(v)
                if (p != null) return SharedTarget(p, sharedName ?: name.ifBlank { "Shared location" }, null, address = sharedAddress)
                if (textFallback == null) textFallback = v
            }
            // @lat,lng, ll= and center= commonly describe the map viewport, not the selected POI.
            // Do not silently route to the map centre; use the shared address/name fallback instead.
            if (atRe.containsMatchIn(u) || param(u, "ll") != null || param(u, "center") != null) {
                android.util.Log.w("ExternalLinks", "Google Maps URL has viewport coordinates; not using them as destination")
            }
            val ftid = ftidFromUrl(u)
            if (!textFallback.isNullOrBlank()) {
                if (sharedAddress != null) {
                    val query = listOf(sharedLines.getOrNull(postcodeIndex), sharedAddress).filterNotNull().joinToString(" ")
                    return SharedTarget(null, sharedName ?: name.ifBlank { sharedAddress }, query, ftid = ftid, address = sharedAddress)
                }
                return SharedTarget(null, name.ifBlank { textFallback }, textFallback, ftid = ftid)
            }
            // FTID-only Google Maps URLs identify the selected feature but do not expose its coordinates.
            // Inspect the page response for diagnostics only; do not mistake unrelated map coordinates for the POI.
            if (ftid != null) {
                onDiagnostic?.invoke("googleMapsFtid=$ftid")
                if (hostOf(u) == "www.google.com" || hostOf(u) == "maps.google.com") {
                    val (redirectPoint, redirectDiagnostic) = resolveFtidRedirect(ftid)
                    onDiagnostic?.invoke(redirectDiagnostic)
                    if (redirectPoint != null) {
                        return SharedTarget(redirectPoint, sharedName ?: name.ifBlank { "Shared location" }, null, address = sharedAddress)
                    }
                    val (cidPoint, cidDiagnostic) = resolveCidRedirect(ftid)
                    onDiagnostic?.invoke(cidDiagnostic)
                    if (cidPoint != null) {
                        return SharedTarget(cidPoint, sharedName ?: name.ifBlank { "Shared location" }, null, address = sharedAddress)
                    }
                    onDiagnostic?.invoke(inspectGoogleMapsHtml(u, ftid))
                }
            }
            // Address lookup is only a fallback when the URL contains no usable coordinate.
            if (sharedAddress != null) {
                val query = listOf(sharedLines.getOrNull(postcodeIndex), sharedAddress).filterNotNull().joinToString(" ")
                return SharedTarget(null, sharedName ?: name.ifBlank { sharedAddress }, query, ftid = ftid)
            }
            if (name.isNotBlank()) return SharedTarget(null, name, name, ftid = ftid)
            if (before.isNotBlank()) return SharedTarget(null, before, before)
            return null
        }
        ll(text)?.let { return SharedTarget(it, "Shared location", null) }
        // Google Maps commonly shares postcode + address + place name, sometimes on one line.
        // Keep only the postal code and street address in the geocoding query: the trailing POI
        // name can trigger category/brand matching or make an otherwise valid address fail.
        val lines = text.lines().map { it.trim().trim(' ', ',', '、') }.filter { it.isNotEmpty() }
        val postcode = Regex("〒?\\s*\\d{3}-?\\d{4}")
        val firstLine = lines.firstOrNull().orEmpty()
        val postcodeMatch = postcode.find(firstLine)
        if (postcodeMatch != null) {
            val postal = postcodeMatch.value.replace(Regex("\\s+"), "")
            val afterPostcode = firstLine.substring(postcodeMatch.range.last + 1).trim()
            val addressSeparators = "[-‐‑‒–—−ー－]"
            val japaneseDigits = "[0-9０-９]"
            // Preserve the complete chome and lot number, e.g. 久保田１丁目５−４７.
            val chomeAddressPattern = Regex("^(.*?${japaneseDigits}+丁目\\s*${japaneseDigits}+(?:${addressSeparators}\\s*${japaneseDigits}+)?)")
            val generalAddressPattern = Regex("^(.*?${japaneseDigits}+(?:番地?の?${japaneseDigits}+)?(?:${addressSeparators}\\s*${japaneseDigits}+)?)")
            val address = (chomeAddressPattern.find(afterPostcode) ?: generalAddressPattern.find(afterPostcode))
                ?.groupValues?.get(1)?.trim().orEmpty()
            if (address.length >= 4) {
                val sharedName = afterPostcode.removePrefix(address).trim().ifBlank { lines.getOrNull(1).orEmpty() }
                val query = "$postal $address"
                return SharedTarget(null, sharedName.ifBlank { address }, query.take(160), address = query)
            }
        }
        val postcodeFirst = firstLine.let { Regex("^(〒?\\s*\\d{3}-?\\d{4}|\\d{3}-?\\d{4})$").matches(it) }
        if (postcodeFirst && lines.size >= 2) {
            val address = lines[1]
            val name = lines.getOrNull(2)?.takeIf { it.length >= 2 } ?: address
            val query = listOf(lines[0], address).joinToString(" ")
            return if (address.length >= 2) SharedTarget(null, name, query.take(160), address = query) else null
        }
        val q = if (lines.size >= 2) lines.first() else lines.firstOrNull().orEmpty()
        return if (q.length >= 2) SharedTarget(null, q, q.take(120)) else null
    }
}
