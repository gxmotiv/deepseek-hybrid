package com.wskbuild.mydeepseek.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.crypto.digests.SHA3Digest
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Base64
import java.util.concurrent.TimeUnit

class DeepSeekWebClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }
    private val media = "application/json".toMediaType()

    data class Answer(val text: String, val reasoning: String, val messageId: String?)

    suspend fun validate(token: String): Boolean = runCatching { createSession(token); true }.getOrDefault(false)

    suspend fun createSession(token: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$BASE/chat_session/create").headers(headers(token))
            .post("{}".toRequestBody(media)).build()
        http.newCall(req).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            check(response.isSuccessful) { "DeepSeek session HTTP ${response.code}: ${raw.take(240)}" }
            val data = json.parseToJsonElement(raw).jsonObject["data"]?.jsonObject
            val id = data?.get("biz_data")?.jsonObject?.get("id")?.jsonPrimitive?.content
                ?: data?.get("chat_session")?.jsonObject?.get("id")?.jsonPrimitive?.content
            id ?: error("DeepSeek response did not contain a session id")
        }
    }

    suspend fun complete(
        token: String, prompt: String, model: String, thinking: Boolean,
        onText: (String) -> Unit = {}, onReasoning: (String) -> Unit = {}
    ): Answer = withContext(Dispatchers.IO) {
        val session = createSession(token)
        val pow = powHeader(token)
        val body = buildJsonObject {
            put("chat_session_id", session)
            put("parent_message_id", JsonNull)
            put("model", model)
            put("prompt", prompt)
            put("ref_file_ids", buildJsonArray {})
            put("thinking_enabled", thinking)
            put("search_enabled", false)
        }.toString().toRequestBody(media)
        val builder = Request.Builder().url("$BASE/chat/completion").headers(headers(token)).post(body)
        if (pow != null) builder.header("x-ds-pow-response", pow)
        http.newCall(builder.build()).execute().use { response ->
            val rawError = if (response.isSuccessful) "" else response.body?.string().orEmpty()
            check(response.isSuccessful) { "DeepSeek completion HTTP ${response.code}: ${rawError.take(300)}" }
            val source = response.body?.source() ?: error("DeepSeek returned an empty stream")
            val text = StringBuilder()
            val reasoning = StringBuilder()
            val emitted = HashMap<String, Int>()
            var event = ""
            var messageId: String? = null
            BufferedReader(InputStreamReader(source.inputStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.startsWith("event:")) { event = line.substringAfter(':').trim(); continue }
                    if (!line.startsWith("data:")) continue
                    val raw = line.substringAfter(':').trim()
                    if (raw.isEmpty() || raw == "[DONE]") continue
                    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                    if (event == "ready") {
                        messageId = obj["response_message_id"]?.jsonPrimitive?.contentOrNull()
                        event = ""
                        continue
                    }
                    event = ""
                    val v = obj["v"]
                    val responseObj = (v as? JsonObject)?.get("response") as? JsonObject
                    if (responseObj != null) {
                        messageId = responseObj["message_id"]?.jsonPrimitive?.contentOrNull() ?: messageId
                        val fragments = responseObj["fragments"] as? JsonArray ?: continue
                        fragments.forEachIndexed { index, element ->
                            val fragment = element as? JsonObject ?: return@forEachIndexed
                            val id = fragment["id"]?.jsonPrimitive?.contentOrNull() ?: index.toString()
                            val content = fragment["content"]?.jsonPrimitive?.contentOrNull() ?: return@forEachIndexed
                            val previous = emitted[id] ?: 0
                            if (content.length <= previous) return@forEachIndexed
                            val delta = content.substring(previous)
                            emitted[id] = content.length
                            if (fragment["type"]?.jsonPrimitive?.content == "THINK") {
                                reasoning.append(delta); onReasoning(delta)
                            } else {
                                text.append(delta); onText(delta)
                            }
                        }
                        continue
                    }
                    val path = obj["p"]?.jsonPrimitive?.contentOrNull()
                    val value = obj["v"]
                    if (path == "response/fragments" && value is JsonArray) {
                        value.forEachIndexed { index, element ->
                            val f = element as? JsonObject ?: return@forEachIndexed
                            val id = f["id"]?.jsonPrimitive?.contentOrNull() ?: index.toString()
                            val content = f["content"]?.jsonPrimitive?.contentOrNull() ?: return@forEachIndexed
                            val old = emitted[id] ?: 0
                            if (content.length > old) {
                                val delta = content.substring(old); emitted[id] = content.length
                                if (f["type"]?.jsonPrimitive?.content == "THINK") { reasoning.append(delta); onReasoning(delta) }
                                else { text.append(delta); onText(delta) }
                            }
                        }
                    } else if (path?.endsWith("/content") == true && value is JsonPrimitive && value.isString) {
                        val delta = value.content
                        text.append(delta); onText(delta)
                    }
                }
            }
            Answer(text.toString(), reasoning.toString(), messageId)
        }
    }

    private fun powHeader(token: String): String? = runCatching {
        val body = buildJsonObject { put("target_path", "/api/v0/chat/completion") }.toString().toRequestBody(media)
        val req = Request.Builder().url("$BASE/chat/create_pow_challenge").headers(headers(token)).post(body).build()
        http.newCall(req).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val challenge = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                .getValue("data").jsonObject.getValue("biz_data").jsonObject.getValue("challenge").jsonPrimitive.content.let { json.parseToJsonElement(it).jsonObject }
            val algorithm = challenge["algorithm"]?.jsonPrimitive?.content ?: "DeepSeekHashV1"
            val value = challenge["challenge"]?.jsonPrimitive?.content ?: return@runCatching null
            val salt = challenge["salt"]?.jsonPrimitive?.content ?: ""
            val expires = challenge["expire_at"]?.jsonPrimitive?.content?.toLongOrNull() ?: return@runCatching null
            val difficulty = challenge["difficulty"]?.jsonPrimitive?.content?.toIntOrNull() ?: 4
            var nonce = 0L
            while (nonce < Long.MAX_VALUE) {
                val signature = sha3("${salt}_${expires}_${nonce}")
                if (signature.take(difficulty).all { it == '0' }) break
                nonce++
            }
            val signature = sha3("${salt}_${expires}_${nonce}")
            val payload = buildJsonObject {
                put("algorithm", algorithm); put("challenge", value); put("salt", salt)
                put("answer", nonce); put("signature", signature); put("target_path", "/api/v0/chat/completion")
            }.toString()
            Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
        }
    }.getOrNull()

    private fun sha3(value: String): String {
        val digest = SHA3Digest(256)
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(bytes, 0, bytes.size)
        val out = ByteArray(digest.digestSize)
        digest.doFinal(out, 0)
        return out.joinToString("") { "%02x".format(it) }
    }

    private fun headers(token: String) = okhttp3.Headers.Builder()
        .add("Content-Type", "application/json")
        .add("User-Agent", "Mozilla/5.0 (Linux; Android 10)")
        .add("Origin", "https://chat.deepseek.com")
        .add("Referer", "https://chat.deepseek.com/")
        .add("Authorization", "Bearer $token").build()

    companion object { private const val BASE = "https://chat.deepseek.com/api/v0" }
}
