package inc.`fun`.joyride.plan

import android.content.Context
import android.net.Uri
import android.util.Base64
import inc.`fun`.joyride.ChatLogin
import java.net.URL
import java.security.*
import java.security.spec.RSAPublicKeySpec
import java.math.BigInteger
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal class PlanLogin(ctx: Context) {
    private val vault = ChatLogin(ctx, true)
    private val settings = ctx.getSharedPreferences("plan_registration", Context.MODE_PRIVATE)
    private val issuer = "https://auth.openai.com"
    private val resource = "https://api.openai.com/v1"
    private val callback = "http://127.0.0.1:1455/auth/callback"
    val signedIn get() = vault.signedIn
    private fun encode(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun decode(s: String) = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP)
    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })
    private fun request(url: String, fields: Map<String,String>? = null): JSONObject {
        require(Uri.parse(url).let { it.scheme == "https" && it.host == "auth.openai.com" })
        val c = URL(url).openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 12000
            c.readTimeout = 15000
            if (fields != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type","application/x-www-form-urlencoded")
                c.outputStream.use { out -> out.write(fields.entries.joinToString("&") { it.key+"="+Uri.encode(it.value) }.toByteArray()) }
            }
            if (c.responseCode != 200) throw ChatLogin.ExchangeFailed(c.responseCode)
            val raw = c.inputStream.use { String(it.readNBytes(262144)) }
            return if (raw.isBlank()) JSONObject() else JSONObject(raw)
        } finally { c.disconnect() }
    }
    private fun discovery() = request("$issuer/.well-known/openid-configuration").also { check(it.getString("issuer") == issuer) }
    private fun verify(jwt: String, client: String, nonce: String): String {
        val parts = jwt.split('.')
        require(parts.size == 3)
        val header = JSONObject(String(decode(parts[0])))
        require(header.getString("alg") == "RS256")
        val keys = request(discovery().getString("jwks_uri")).getJSONArray("keys")
        val k = (0 until keys.length()).map { keys.getJSONObject(it) }.single {
            it.optString("kid") == header.getString("kid") && it.optString("kty") == "RSA" && it.optString("use","sig") == "sig"
        }
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(
            BigInteger(1,decode(k.getString("n"))),BigInteger(1,decode(k.getString("e")))))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(key)
        verifier.update((parts[0]+"."+parts[1]).toByteArray())
        check(verifier.verify(decode(parts[2])))
        val claims = JSONObject(String(decode(parts[1])))
        val aud = claims.optJSONArray("aud")
        check(claims.optString("aud") == client || (aud != null && (0 until aud.length()).any { aud.getString(it)==client } &&
            (aud.length()==1 || claims.optString("azp")==client)))
        check(claims.getString("iss")==issuer && claims.getString("nonce")==nonce && claims.getLong("exp")>System.currentTimeMillis()/1000)
        return claims.getString("sub").also { require(it.isNotBlank()) }
    }
    suspend fun login(open: suspend (Uri, () -> Unit) -> Boolean, returned: suspend () -> Unit) {
        val host = settings.getString("host",null) ?: ("urn:uuid:"+UUID.randomUUID()).also {
            check(settings.edit().putString("host",it).commit())
        }
        val previous = settings.getString("client",null)
        val state = random()
        val nonce = random()
        val verifier = random()
        val url = Uri.parse("$issuer/api/accounts/authorize").buildUpon()
        if (previous == null) url.appendQueryParameter("agent_name_hint","Capri")
        mapOf("client_id" to (previous ?: "dynamic_agent_client"), "ext_agent_host_id" to host,
            "response_type" to "code","redirect_uri" to callback,"state" to state,"nonce" to nonce,
            "resource" to resource,"scope" to "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct",
            "code_challenge_method" to "S256","code_challenge" to encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        ).forEach { (k,v) -> url.appendQueryParameter(k,v) }
        val result = vault.receiveCode(url.build(),state,open)
        returned()
        val client = requireNotNull(result.getQueryParameter("client_id") ?: previous)
        require(client.isNotBlank() && client != "dynamic_agent_client" && (previous==null || previous==client))
        val data = exchange(client,mapOf("grant_type" to "authorization_code","code" to result.getQueryParameter("code")!!,
            "redirect_uri" to callback,"code_verifier" to verifier))
        val subject = verify(data.getString("id_token"),client,nonce)
        check(previous==null || settings.getString("subject",null)==subject)
        grant(data)
        check(settings.edit().putString("client",client).putString("subject",subject).commit())
        vault.saveSession(data)
    }
    private fun exchange(client: String, fields: Map<String,String>): JSONObject {
        val data = request("$issuer/api/accounts/oauth/token", fields + mapOf("resource" to resource,"client_id" to client))
        require(data.getString("token_type").equals("Bearer",true))
        return data.put("client",client).put("expires",System.currentTimeMillis()+data.getLong("expires_in")*1000)
    }
    private fun grant(data: JSONObject) = PlanResponses.Grant(data.getString("access_token"),data.getString("scope").split(" ").toSet())
    @Synchronized fun current(): PlanResponses.Grant {
        val old = vault.readSession()
        if (old.getLong("expires")>System.currentTimeMillis()+60000) return grant(old)
        val data = exchange(old.getString("client"),mapOf("grant_type" to "refresh_token","refresh_token" to old.getString("refresh_token")))
        for (k in listOf("refresh_token","scope","id_token")) if (!data.has(k)) data.put(k,old.getString(k))
        return grant(data).also { vault.saveSession(data) }
    }
    @Synchronized fun signOut(): Boolean {
        val ok = runCatching {
            val old = vault.readSession()
            request(discovery().getString("revocation_endpoint"), mapOf("client_id" to old.getString("client"),
                "token" to old.getString("refresh_token"), "token_type_hint" to "refresh_token"))
        }.isSuccess
        vault.signOut()
        return ok
    }
}
