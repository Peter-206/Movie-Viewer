package com.movieshelf.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

// Input: Optional pinned DER bytes. Output: TLS trust policy. Goal: Isolate certificate discovery from authenticated traffic.
// Description: Only the inspection socket may omit the pin. Hostname verification remains in OkHttp.
private class HostTrust(private val pinnedCertificate: ByteArray? = null) : X509TrustManager {
    // Input: Server chain and auth algorithm. Output: Accepted certificate or exception. Goal: Require the exact paired leaf.
    // Description: A matching leaf is still checked for validity dates.
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (pinnedCertificate == null) return
        // Input: Presented chain. Output: Leaf certificate. Goal: Verify the paired identity. Description: Reject an empty chain.
        val leaf = chain.firstOrNull() ?: throw CertificateException("Host certificate missing.")
        if (!pinnedCertificate.contentEquals(leaf.encoded)) throw CertificateException("Host certificate changed.")
        leaf.checkValidity()
    }

    // Input: Client chain and algorithm. Output: Exception. Goal: Restrict trust to hosts. Description: Client auth is unused.
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        throw CertificateException("Client certificates are unsupported.")
    }

    // Input: None. Output: Empty issuer list. Goal: Implement the TLS trust interface. Description: No CA issuers are configured.
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

// Input: Trust policy. Output: TLS context. Goal: Create scoped socket factories. Description: Platform protocols and randomness are retained.
private fun tlsContext(trust: HostTrust) = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }

// Input: IPv4 address. Output: Host certificate DER. Goal: Inspect the pairing identity. Description: No HTTP traffic is sent.
private fun inspectHost(address: String): ByteArray = Socket().use { socket ->
    socket.connect(InetSocketAddress(address, 8443), 5000)
    (tlsContext(HostTrust()).socketFactory.createSocket(socket, address, 8443, true) as SSLSocket).use { tls ->
        tls.soTimeout = 5000
        tls.startHandshake()
        tls.session.peerCertificates.first().encoded
    }
}

// Input: Pairing fields. Output: Confirmed source. Goal: Save only hosts that pass the code and authenticated catalog checks.
// Description: The certificate and derived token are the only credentials returned.
suspend fun pairHost(addressInput: String, code: String, password: String, name: String): Source {
    // Input: Address field. Output: Trimmed IPv4. Goal: Validate the route. Description: Reject URLs and hostnames.
    val address = addressInput.trim()
    require(Regex("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}").matches(address) &&
        address.split('.').all { part -> part.toInt() <= 255 && part.toInt().toString() == part }) { "Enter the host IPv4 address." }
    require(password.isNotEmpty()) { "Enter the host password." }
    // Input: Host address. Output: DER bytes. Goal: Check user-supplied pairing proof. Description: No token exists yet.
    val certificate = inspectHost(address)
    require(pairingCode(certificate) == code.filterNot(Char::isWhitespace).uppercase()) {
        "Pairing code does not match the host."
    }
    // Input: Verified DER and password. Output: Candidate source. Goal: Confirm credentials. Description: A catalog error prevents saving.
    val source = Source(name.trim().ifBlank { address }.take(80), address,
        Base64.getEncoder().encodeToString(certificate), passwordToken(password))
    Host(source).catalog()
    return source
}

// Input: HTTP status. Output: Terminal request error. Goal: Keep HTTP responses out of IO retries.
// Description: Unauthorized responses retain the pairing message.
// Input (status): Response code. Output: Exception message. Goal: Identify the HTTP failure. Description: From the host response.
private class HostHttpFailure(status: Int) :
    Exception(if (status == 401) "Host rejected the password." else "Host returned HTTP $status.")

// Input: Saved source. Output: Authenticated host client. Goal: Share one pinned transport across routes and playback.
// Description: Redirects and automatic retries are disabled, including for the play-count POST.
class Host(private val source: Source) {
    // Input: Three permits. Output: Shared poster limiter. Goal: Limit simultaneous work on this host.
    // Description: Each catalog host shares its permits across all screens.
    internal val posterDownloads = Semaphore(3)
    // Input: Stored IP. Output: HTTPS origin. Goal: Scope requests. Description: The host port is fixed.
    private val origin = "https://${source.address}:8443"
    // Input: Stored certificate. Output: Exact-leaf trust manager. Goal: Reject certificate replacements. Description: No system CAs are consulted.
    private val trust = HostTrust(Base64.getDecoder().decode(source.certificate))
    // Input: Exact-leaf TLS policy. Output: HTTP client. Goal: Maintain normal hostname checks and attach the host token.
    // Description: Media3 Range headers pass through the interceptor.
    val client = OkHttpClient.Builder()
        .sslSocketFactory(tlsContext(trust).socketFactory, trust)
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .addInterceptor { chain ->
            require(chain.request().url.toString().startsWith("$origin/") && chain.request().url.query == null)
            chain.proceed(chain.request().newBuilder()
                .header("Authorization", "Bearer ${source.token}")
                .header("Connection", "close")
                .header("Accept-Encoding", "identity")
                .build())
        }
        // Input: Wire response. Output: Host API response. Goal: Keep 503 terminal. Description: OkHttp follows Retry-After: 0 even with connection retries disabled.
        .addNetworkInterceptor { chain ->
            // Input: Network exchange. Output: Original response. Goal: Detect a 503 before OkHttp handles follow-ups. Description: Media responses retain their headers.
            val response = chain.proceed(chain.request())
            if (response.code == 503 && !response.request.url.encodedPath.startsWith("/media/")) {
                response.newBuilder().removeHeader("Retry-After").build()
            } else response
        }.build()

    // Input: Catalog copy. Output: Media URL. Goal: Feed Media3. Description: Validate the opaque version-index route suffix.
    fun mediaUrl(copy: MovieCopy) = "$origin/media/${mediaId(copy.id)}"

    // Input: Catalog ID. Output: Route-safe ID. Goal: Restrict the URL to the media namespace. Description: Only unsigned decimal components are valid.
    private fun mediaId(id: String): String {
        require(mediaIdPattern.matches(id))
        return id
    }

    // Input: Route and method. Output: HTTP response or exception. Goal: Handle response statuses consistently.
    // Description: Successful responses are closed by the caller.
    // Input (path): Relative route. Output: Request URL suffix. Goal: Select the resource. Description: Uses the pinned origin.
    // Input (post): Method flag. Output: HTTP method. Goal: Distinguish reads and play counts. Description: GET is the default.
    private fun request(path: String, post: Boolean = false): okhttp3.Response {
        // Input: Method and route. Output: Built request. Goal: Read or count a play. Description: POST sends an empty body.
        val request = Request.Builder().url("$origin$path").apply { if (post) post(ByteArray(0).toRequestBody()) }.build()
        // Input: Built request. Output: Host response. Goal: Enforce expected status. Description: Only 200 returns a response.
        val response = client.newCall(request).execute()
        if (response.code == 200) return response
        response.close()
        throw HostHttpFailure(response.code)
    }

    // Input: Route label and attempt failure. Output: Warning. Goal: Diagnose network failures without leaking credentials.
    // Description: Strip the token before truncating the exception message.
    // Input (route): Fixed endpoint name. Output: Log label. Goal: Identify the failing operation. Description: Contains no request data.
    // Input (attempt): One-based index. Output: Log attempt number. Goal: Track retries. Description: Relative to the current retry batch.
    // Input (failure): Exception. Output: Class and sanitized message. Goal: Explain the failure. Description: The stack trace is omitted.
    internal fun logFailure(route: String, attempt: Int, failure: Exception) {
        Log.w("MovieShelf", "$route attempt $attempt failed: ${failure.javaClass.simpleName}: " +
            failure.message.orEmpty().replace(source.token, "[redacted]").take(200))
    }

    // Input: Paired host. Output: Catalog copies. Goal: Browse movies. Description: A successful catalog is required.
    suspend fun catalog(): List<MovieCopy> =
        retryHostRequest(onFailure = { attempt, failure -> logFailure("/catalog", attempt, failure) }) {
            request("/catalog").use { parseCatalog(it.body!!.string(), source) }
        }

    // Input: Paired host. Output: Database summary or error. Goal: Attach movie information. Description: A 503 means the host has no metadata available.
    // Input (delaysMillis): Backoff schedule. Output: Retry gaps. Goal: Support initial and background loads. Description: Defaults to the shared schedule.
    internal suspend fun metadata(delaysMillis: List<Long> = retryDelaysMillis): HostMetadata =
        retryHostRequest(delaysMillis, onFailure = { attempt, failure -> logFailure("/metadata", attempt, failure) }) {
            request("/metadata").use { parseHostMetadata(it.body!!.string(), source) }
        }

    // Input: Catalog copy. Output: Optional bitmap. Goal: Present host artwork. Description: Sample oversized covers before caching.
    fun poster(copy: MovieCopy): Bitmap = request("/poster/${mediaId(copy.id)}").use { response ->
        // Input: JPEG response. Output: Encoded artwork. Goal: Decode twice for sampling. Description: The host bounds the encoded size.
        val bytes = response.body!!.bytes()
        // Input: Encoded artwork. Output: Dimensions. Goal: Limit decode size. Description: First pass reads only bounds.
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.RGB_565
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 720) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("Poster bitmap could not be decoded.")
    }

    // Input: Catalog copy. Output: Container label such as MP4, MKV or WEBM, or null. Goal: Fill the Preview FORMAT stat.
    // Description: HEAD returns the host's media Content-Type without sending video bytes.
    suspend fun mediaFormat(copy: MovieCopy): String? =
        retryHostRequest(onFailure = { attempt, failure -> logFailure("/media HEAD", attempt, failure) }) {
            client.newCall(Request.Builder().url(mediaUrl(copy)).head().build()).execute().use { response ->
                if (response.code != 200) throw HostHttpFailure(response.code)
                when (response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()) {
                    "video/mp4" -> "MP4"
                    "video/x-matroska" -> "MKV"
                    "video/webm" -> "WEBM"
                    else -> null
                }
            }
        }

    // Input: Row IDs from this host. Output: Optional latest count. Goal: Count one play across database copies.
    // Description: Match the desktop limit of 64 IDs per host.
    // Input (ids): Host database row IDs. Output: Route IDs. Goal: Target matching rows. Description: The POST has one attempt to prevent duplicate counts.
    suspend fun countPlay(ids: List<Long>): Long? =
        retryHostRequest(emptyList(), onFailure = { attempt, failure -> logFailure("/play", attempt, failure) }) {
            request("/play/${ids.take(64).joinToString(",")}", post = true).use {
                // Input: Play response. Output: Decoded object. Goal: Read current count. Description: Null means no matching row.
                val body = JSONObject(it.body!!.string())
                if (body.isNull("count")) null else body.getLong("count")
            }
        }
}

// Input: Application context. Output: App-private source store. Goal: Restore paired hosts. Description: Only certificate, token, address and name are persisted.
class SourceStore(context: Context) {
    // Input: Application context. Output: Private preferences. Goal: Save paired settings. Description: Manifest disables backup.
    private val preferences = context.getSharedPreferences("sources", Context.MODE_PRIVATE)

    // Input: Saved JSON. Output: Paired sources. Goal: Restore sessions. Description: An empty installation starts without hosts.
    fun load(): List<Source> = JSONArray(preferences.getString("servers", "[]")).run {
        List(length()) { index ->
            // Input: Index. Output: Saved source object. Goal: Restore identity. Description: Reads the fields written by save.
            val source = getJSONObject(index)
            Source(source.getString("name"), source.getString("address"), source.getString("certificate"), source.getString("token"))
        }
    }

    // Input: Updated ordered sources. Output: Persisted credentials. Goal: Keep additions and removals. Description: Passwords are never written.
    fun save(sources: List<Source>) {
        // Input: Ordered sources. Output: JSON array. Goal: Preserve desktop merge precedence. Description: First added source is first.
        val encoded = JSONArray(sources.map { source ->
            JSONObject().put("name", source.name).put("address", source.address)
                .put("certificate", source.certificate).put("token", source.token)
        })
        preferences.edit().putString("servers", encoded.toString()).apply()
    }
}

// Input: Host and copy. Output: Reusable cover bitmap. Goal: Avoid downloading the same art for grids and previews.
// Description: Cache is limited to 48 MiB and scoped to the app process.
class PosterCache {
    // Input: Decoded bitmaps. Output: Byte-bounded LRU. Goal: Limit memory use. Description: The key includes the source and versioned ID.
    private val cache = object : LruCache<MovieCopy, Bitmap>(48 * 1024 * 1024) {
        // Input: Copy and bitmap. Output: Bytes. Goal: Account for memory. Description: Use Android's allocation size.
        override fun sizeOf(key: MovieCopy, value: Bitmap) = value.allocationByteCount
    }

    // Input: Host and copy. Output: Artwork or null. Goal: Reuse successful cover downloads. Description: A failed request may be fetched again.
    // Input (host): Paired client. Output: Request and permits. Goal: Share host limits. Description: Used on the IO dispatcher.
    // Input (copy): Catalog entry. Output: Cache key and poster ID. Goal: Identify artwork. Description: The ID is versioned.
    suspend fun load(host: Host, copy: MovieCopy): Bitmap? {
        return try {
            retryHostRequest(onFailure = { attempt, failure -> host.logFailure("/poster", attempt, failure) }) {
                cache.get(copy) ?: host.posterDownloads.withPermit {
                    cache.get(copy) ?: host.poster(copy).also { cache.put(copy, it) }
                }
            }
            // Input: Failed request or decode. Output: Error class. Goal: Diagnose without credentials. Description: Only IO failures are retried.
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            null
        }
    }
}
