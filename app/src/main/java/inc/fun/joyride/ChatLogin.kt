package inc.`fun`.joyride

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import org.json.JSONObject
import java.net.*
import java.security.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

/** Public-client PKCE. Only the system browser sees the login page. */
class ChatLogin(context: Context) {
    companion object {
        // Finish before Android's three-minute shortService limit, including the last socket read.
        private const val CALLBACK_TIMEOUT_MS = 170_000L
        private val refreshLock = ReentrantLock()
        private val sessionLock = Any()
        const val RETURN_SCHEME = "inc.fun.joyride.signin"
    }

    private val returnMessage = context.getString(R.string.return_to_finish)
    private val declinedMessage = context.getString(R.string.login_cancelled)
    private val store = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val client = "app_EMoamEEZ73f0CkXaXp7hrann"
    private val issuer = "https://auth.openai.com"
    private val callback = "http://127.0.0.1:1455/auth/callback"
    private val alias = "joyride.login"
    val signedIn get() = store.contains("session")

    private fun key(): Key {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keys.getKey(alias, null) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, PURPOSE_ENCRYPT or PURPOSE_DECRYPT)
                .setBlockModes(BLOCK_MODE_GCM).setEncryptionPaddings(ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun signOut() = synchronized(sessionLock) {
        store.edit().clear().apply()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    private fun encode(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })

    suspend fun login(
        switching: Boolean = false,
        openBrowser: suspend (Uri, cancel: () -> Unit) -> Boolean,
        awaitReturn: suspend () -> Unit
    ) {
        val state = random()
        val verifier = random()
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val query = mapOf("response_type" to "code", "client_id" to client, "redirect_uri" to callback,
            "scope" to "openid profile email offline_access", "state" to state,
            "code_challenge" to challenge, "code_challenge_method" to "S256",
            "id_token_add_organizations" to "true", "codex_cli_simplified_flow" to "true",
            "originator" to "skydroid")
        val url = Uri.parse("$issuer/oauth/authorize").buildUpon()
        if (switching) {
            url.appendQueryParameter("prompt", "select_account")
            // Let the browser offer another workspace even with the same email.
            runCatching { ChatCredentials.stored(readSession()).accountId }.getOrNull()?.let {
                url.appendQueryParameter("current_workspace_id", it)
            }
        }
        query.forEach { (k,v) -> url.appendQueryParameter(k,v) }
        val code = receiveCode(url.build(), state, openBrowser)
        // Android can block DNS for the whole time the browser is in front.
        // Close the listener first and hold the one-time code only in memory.
        awaitReturn()
        exchange(mapOf("grant_type" to "authorization_code", "code" to code,
            "redirect_uri" to callback, "code_verifier" to verifier))
    }

    private suspend fun receiveCode(
        url: Uri, state: String, openBrowser: suspend (Uri, cancel: () -> Unit) -> Boolean
    ): String {
        ServerSocket().use { server ->
            server.reuseAddress = true
            server.bind(InetSocketAddress("127.0.0.1", 1455))
            val autoReturn = openBrowser(url, server::close)
            val until = android.os.SystemClock.elapsedRealtime() + CALLBACK_TIMEOUT_MS
            while (android.os.SystemClock.elapsedRealtime() < until) {
                val connection = try {
                    server.soTimeout = (until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1).toInt()
                    server.accept()
                } catch (failure: SocketException) {
                    if (server.isClosed) throw Denied()
                    throw failure
                }
                connection.use client@{ socket ->
                    socket.soTimeout = 3000
                    val line = runCatching {
                        val input = socket.getInputStream().buffered()
                        buildString {
                            while (length < 16384 && android.os.SystemClock.elapsedRealtime() < until) {
                                val c = input.read()
                                if (c < 0 || c == 10) break
                                append(c.toChar())
                            }
                        }
                    }.getOrNull() ?: return@client
                    if (!line.startsWith("GET /auth/callback?")) return@client
                    val uri = Uri.parse(line.split(" ")[1])
                    if (uri.getQueryParameter("state") != state) return@client
                    val code = uri.getQueryParameter("code")?.takeIf {
                        it.isNotBlank() && uri.getQueryParameter("error") == null
                    }
                    val body = (if (code != null) returnMessage else declinedMessage).toByteArray(Charsets.UTF_8)
                    runCatching {
                        val output = socket.getOutputStream()
                        // The Auth Tab consumes this fixed redirect only to close itself.
                        // Never forward the callback parameters to another URI.
                        val status = if (autoReturn) "302 Found\r\nLocation: $RETURN_SCHEME://complete" else "200 OK"
                        output.write(("HTTP/1.1 $status\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
                            "Content-Type: text/plain; charset=utf-8\r\nConnection: close\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray())
                        output.write(body)
                    }
                    return code ?: throw Denied()
                }
            }
            throw SocketTimeoutException("Sign-in expired")
        }
    }

    class Denied : Exception()
    class ExchangeFailed(val status: Int) : Exception()

    private fun readSession(): JSONObject = synchronized(sessionLock) {
        decodeSession(store.getString("session", "") ?: "")
    }

    private fun decodeSession(encoded: String): JSONObject {
        val data = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOf(12)))
        return JSONObject(String(cipher.doFinal(data, 12, data.size - 12)))
    }

    internal fun access(rejected: ChatCredentials?, budgetMs: Int): ChatCredentials {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        if (!refreshLock.tryLock(remaining(deadline).toLong(), TimeUnit.MILLISECONDS))
            throw SocketTimeoutException("Sign-in refresh timed out")
        try {
            // Re-read after acquiring the lock: another peer may have rotated
            // the refresh token while this peer was waiting.
            val (encoded, auth) = synchronized(sessionLock) {
                val saved = store.getString("session", null) ?: throw Denied()
                saved to decodeSession(saved)
            }
            val credentials = ChatCredentials.stored(auth)
            if (rejected != null && !rejected.canRetryWith(credentials)) throw Denied()
            val valid = auth.getLong("expires") > System.currentTimeMillis() + 60_000
            if (valid && (rejected == null || rejected.token != credentials.token)) return credentials
            return exchange(mapOf("grant_type" to "refresh_token", "refresh_token" to auth.getString("refresh_token")),
                credentials, deadline, encoded)
        } finally { refreshLock.unlock() }
    }

    private fun remaining(deadline: Long): Int {
        val ms = deadline - SystemClock.elapsedRealtime()
        if (ms <= 0) throw SocketTimeoutException("Sign-in exchange timed out")
        return ms.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun exchange(fields: Map<String, String>, refreshing: ChatCredentials? = null,
                         deadline: Long = SystemClock.elapsedRealtime() + 30_000,
                         expectedSession: String? = null): ChatCredentials {
        val request = URL("$issuer/oauth/token").openConnection() as HttpsURLConnection
        try {
            request.instanceFollowRedirects = false
            request.connectTimeout = minOf(10000, remaining(deadline))
            request.readTimeout = minOf(15000, remaining(deadline))
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type","application/x-www-form-urlencoded")
            val body = (fields + ("client_id" to client)).entries.joinToString("&") { (k,v) -> "$k=${Uri.encode(v)}" }
            request.outputStream.use { it.write(body.toByteArray()) }
            request.readTimeout = minOf(15000, remaining(deadline))
            val status = request.responseCode
            if (status != 200) throw ExchangeFailed(status)
            val result = request.inputStream.use { input ->
                val bytes = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    request.readTimeout = minOf(15000, remaining(deadline))
                    val n = input.read(chunk)
                    if (n < 0) break
                    if (bytes.size() + n > 131072) throw java.io.IOException("Oversized sign-in response")
                    bytes.write(chunk, 0, n)
                }
                JSONObject(bytes.toString("UTF-8"))
            }
            val access = ChatCredentials.exchanged(result, refreshing)
            val auth = JSONObject().put("access_token", access.token)
                .put("account_id", access.accountId)
                .put("refresh_token", result.optString("refresh_token").ifEmpty { fields["refresh_token"] })
                .put("expires", System.currentTimeMillis() + result.optLong("expires_in", 3600) * 1000)
            synchronized(sessionLock) {
                // Sign-out or a new browser login wins over a late refresh.
                if (expectedSession != null && store.getString("session", null) != expectedSession) throw Denied()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val bytes = cipher.iv + cipher.doFinal(auth.toString().toByteArray())
                check(store.edit().putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
            }
            return access
        } finally { request.disconnect() }
    }
}
