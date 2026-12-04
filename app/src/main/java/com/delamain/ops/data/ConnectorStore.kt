package com.delamain.ops.data

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Which connectors are on, and their sign-in tokens (encrypted). Runs the MCP OAuth flow itself
 * (discovery → dynamic client registration → PKCE in the browser → token exchange → refresh), because the
 * Claude API only accepts a ready-made token.
 */
class ConnectorStore(private val vault: SecureVault) {

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** Bumped on every change so the UI refreshes. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    fun isConnected(id: String): Boolean {
        val info = ConnectorCatalog.byId(id) ?: return false
        if (!vault.flag("conn_on_$id")) return false
        return info.auth == ConnectorAuth.OPEN || record(id)["access"]?.jsonPrimitive?.contentOrNull.orEmpty().isNotBlank()
    }

    fun connected(): List<ConnectorInfo> = ConnectorCatalog.all.filter { isConnected(it.id) }

    /** Turns on a connector that needs no sign-in. */
    fun enableOpen(id: String) = setOn(id, true)

    /** Saves a pasted API key or access token. */
    fun saveKey(id: String, key: String) {
        saveRecord(id, buildJsonObject { put("access", key.trim()) })
        setOn(id, key.isNotBlank())
    }

    fun disconnect(id: String) {
        vault.setSecret("conn_tok_$id", "")
        setOn(id, false)
    }

    /** A valid token for the API call (refreshed when it's about to expire), or "" for open connectors. */
    suspend fun tokenFor(id: String): String = withContext(Dispatchers.IO) {
        val rec = record(id)
        val access = rec["access"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val expiresAt = rec["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0L
        val refresh = rec["refresh"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (expiresAt > 0 && System.currentTimeMillis() > expiresAt - 60_000 && refresh.isNotBlank()) {
            runCatching {
                val form = FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refresh)
                    .add("client_id", rec.str("clientId"))
                    .apply { rec.str("resource").takeIf { it.isNotBlank() }?.let { add("resource", it) } }
                    .apply { rec.str("clientSecret").takeIf { it.isNotBlank() }?.let { add("client_secret", it) } }
                    .build()
                val tok = postForm(rec.str("tokenEndpoint"), form)
                saveTokens(id, rec, tok)
                return@withContext tok.str("access_token")
            }
        }
        access
    }

    // ---------------- OAuth ----------------

    /** Starts sign-in: returns the page to open in the browser. */
    suspend fun beginOAuth(info: ConnectorInfo): Uri = withContext(Dispatchers.IO) {
        val server = Uri.parse(info.url)
        val origin = "${server.scheme}://${server.authority}"
        val path = server.path.orEmpty().trimEnd('/')

        // 1. Protected-resource metadata: from the 401 header, else the well-known paths.
        val hinted = runCatching {
            http.newCall(Request.Builder().url(info.url).header("Accept", "application/json, text/event-stream").get().build())
                .execute().use { r -> Regex("resource_metadata=\"([^\"]+)\"").find(r.header("WWW-Authenticate").orEmpty())?.groupValues?.get(1) }
        }.getOrNull()
        val prm = listOfNotNull(hinted, "$origin/.well-known/oauth-protected-resource$path", "$origin/.well-known/oauth-protected-resource")
            .firstNotNullOfOrNull { getJson(it) }
        val issuer = prm?.get("authorization_servers")?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull ?: origin
        val resource = prm?.str("resource").orEmpty().ifBlank { info.url }
        val scopes = prm?.get("scopes_supported")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()

        // 2. Authorization-server metadata.
        val iss = Uri.parse(issuer)
        val issOrigin = "${iss.scheme}://${iss.authority}"
        val issPath = iss.path.orEmpty().trimEnd('/')
        val asMeta = listOf(
            "$issOrigin/.well-known/oauth-authorization-server$issPath",
            "$issOrigin/.well-known/openid-configuration$issPath",
            "${issuer.trimEnd('/')}/.well-known/openid-configuration"
        ).distinct().firstNotNullOfOrNull { getJson(it) }
        val authEndpoint = asMeta?.str("authorization_endpoint").orEmpty().ifBlank { "$issOrigin/authorize" }
        val tokenEndpoint = asMeta?.str("token_endpoint").orEmpty().ifBlank { "$issOrigin/token" }
        val registration = asMeta?.str("registration_endpoint").orEmpty().ifBlank { if (asMeta == null) "$issOrigin/register" else "" }
        check(registration.isNotBlank()) { "${info.name} doesn't allow app sign-in. Use Paste token instead." }

        // 3. Register Del as a client.
        val regBody = buildJsonObject {
            put("client_name", "Delamain")
            put("redirect_uris", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(REDIRECT)) })
            put("grant_types", buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive("authorization_code")); add(kotlinx.serialization.json.JsonPrimitive("refresh_token"))
            })
            put("response_types", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("code")) })
            put("token_endpoint_auth_method", "none")
        }
        val reg = http.newCall(
            Request.Builder().url(registration).post(regBody.toString().toRequestBody("application/json".toMediaType())).build()
        ).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            check(r.isSuccessful) { "${info.name} sign-in setup failed (${r.code}). Use Paste token instead." }
            json.parseToJsonElement(raw).jsonObject
        }
        val clientId = reg.str("client_id")

        // 4. PKCE.
        val verifier = randomToken(48)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val state = randomToken(16)
        vault.setSecret("conn_pending", buildJsonObject {
            put("id", info.id); put("state", state); put("verifier", verifier); put("clientId", clientId)
            put("clientSecret", reg.str("client_secret")); put("tokenEndpoint", tokenEndpoint); put("resource", resource)
        }.toString())

        Uri.parse(authEndpoint).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("resource", resource)
            .apply { if (scopes.isNotEmpty()) appendQueryParameter("scope", scopes.joinToString(" ")) }
            .build()
    }

    /** Finishes sign-in from the browser redirect. Returns the connector's name. */
    suspend fun finishOAuth(redirect: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val pending = vault.secret("conn_pending").takeIf { it.isNotBlank() }?.let { json.parseToJsonElement(it).jsonObject }
                ?: error("No sign-in in progress.")
            redirect.getQueryParameter("error")?.let { error("Sign-in was cancelled ($it).") }
            check(redirect.getQueryParameter("state") == pending.str("state")) { "Sign-in didn't match. Try again." }
            val code = redirect.getQueryParameter("code") ?: error("No sign-in code came back.")
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", REDIRECT)
                .add("client_id", pending.str("clientId"))
                .add("code_verifier", pending.str("verifier"))
                .add("resource", pending.str("resource"))
                .apply { pending.str("clientSecret").takeIf { it.isNotBlank() }?.let { add("client_secret", it) } }
                .build()
            val tok = postForm(pending.str("tokenEndpoint"), form)
            val id = pending.str("id")
            saveTokens(id, pending, tok)
            setOn(id, true)
            vault.setSecret("conn_pending", "")
            ConnectorCatalog.byId(id)?.name ?: id
        }
    }

    // ---------------- helpers ----------------

    private fun saveTokens(id: String, base: JsonObject, tok: JsonObject) {
        val expiresIn = tok["expires_in"]?.jsonPrimitive?.longOrNull ?: 0L
        saveRecord(id, buildJsonObject {
            put("access", tok.str("access_token"))
            put("refresh", tok.str("refresh_token").ifBlank { base.str("refresh") })
            put("expiresAt", if (expiresIn > 0) System.currentTimeMillis() + expiresIn * 1000 else 0L)
            put("clientId", base.str("clientId"))
            put("clientSecret", base.str("clientSecret"))
            put("tokenEndpoint", base.str("tokenEndpoint"))
            put("resource", base.str("resource"))
        })
    }

    private fun postForm(url: String, form: FormBody): JsonObject =
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").post(form).build()).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            check(r.isSuccessful) { "Token request failed (${r.code}): ${raw.take(160)}" }
            json.parseToJsonElement(raw).jsonObject.also { check(it.str("access_token").isNotBlank()) { "No access token returned." } }
        }

    private fun getJson(url: String): JsonObject? = runCatching {
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").get().build()).execute().use { r ->
            if (!r.isSuccessful) null else json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
        }
    }.getOrNull()

    private fun record(id: String): JsonObject =
        vault.secret("conn_tok_$id").takeIf { it.isNotBlank() }
            ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())

    private fun saveRecord(id: String, obj: JsonObject) {
        vault.setSecret("conn_tok_$id", obj.toString())
        _version.value++
    }

    private fun setOn(id: String, on: Boolean) {
        vault.setFlag("conn_on_$id", on)
        _version.value++
    }

    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun randomToken(bytes: Int): String {
        val b = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val REDIRECT = "com.delamain.ops://oauth/callback"
    }
}
