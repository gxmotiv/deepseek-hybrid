package com.wskbuild.mydeepseek.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wskbuild.mydeepseek.MainActivity
import com.wskbuild.mydeepseek.R
import com.wskbuild.mydeepseek.auth.DeepSeekUserTokenProvider
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.stop
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.request.receiveText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

class HybridServerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenProvider by lazy { DeepSeekUserTokenProvider(this) }
    private val client by lazy { DeepSeekWebClient() }
    private var server: EmbeddedServer<*, *>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification)
        if (server == null) startServer()
        return START_STICKY
    }

    private fun startServer() {
        scope.launch {
            runCatching {
                server = embeddedServer(Netty, host = "127.0.0.1", port = PORT) {
                    install(CORS) {
                        allowHost("localhost", schemes = listOf("http", "https", "capacitor"))
                        allowHost("127.0.0.1", schemes = listOf("http"))
                        allowMethod(HttpMethod.Get)
                        allowMethod(HttpMethod.Post)
                        allowMethod(HttpMethod.Options)
                        allowHeader(HttpHeaders.ContentType)
                        allowHeader(HttpHeaders.Authorization)
                    }
                    routing {
                        get("/health") { call.respondText("{\"ok\":true}", ContentType.Application.Json) }
                        get("/auth") {
                            val ok = !tokenProvider.getDeepSeekUserToken().isNullOrBlank()
                            call.respondText("{\"ok\":$ok,\"hasToken\":$ok}", ContentType.Application.Json)
                        }
                        post("/auth") {
                            val obj = runCatching { Json.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
                            val token = obj?.get("token")?.jsonPrimitive?.contentOrNull()
                            if (token.isNullOrBlank()) {
                                call.respondText("{\"ok\":false,\"error\":\"missing token\"}", ContentType.Application.Json, HttpStatusCode.BadRequest)
                            } else if (!client.validate(token)) {
                                call.respondText("{\"ok\":false,\"error\":\"invalid token\"}", ContentType.Application.Json, HttpStatusCode.Unauthorized)
                            } else {
                                tokenProvider.setDeepSeekUserToken(token)
                                call.respondText("{\"ok\":true}", ContentType.Application.Json)
                            }
                        }
                        get("/v1/models") {
                            call.respondText("""{"object":"list","data":[{"id":"deepseek-chat","object":"model","owned_by":"deepseek"},{"id":"deepseek-reasoner","object":"model","owned_by":"deepseek"}]}""", ContentType.Application.Json)
                        }
                        post("/v1/chat/completions") {
                            val request = runCatching { Json.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
                            if (request == null) {
                                call.respondText(error("invalid JSON").toString(), ContentType.Application.Json, HttpStatusCode.BadRequest)
                                return@post
                            }
                            val token = tokenProvider.getDeepSeekUserToken()
                            if (token.isNullOrBlank()) {
                                call.respondText(error("no DeepSeek userToken configured").toString(), ContentType.Application.Json, HttpStatusCode.Unauthorized)
                                return@post
                            }
                            val model = request["model"]?.jsonPrimitive?.content ?: "deepseek-chat"
                            val thinking = model.contains("reasoner") || request["reasoning_effort"]?.jsonPrimitive?.contentOrNull()?.let { it != "none" } == true
                            val upstreamModel = if (thinking) "deepseek_reasoner" else "deepseek_chat"
                            val prompt = messagesToPrompt(request["messages"] as? JsonArray)
                            if (prompt.isBlank()) {
                                call.respondText(error("messages must not be empty").toString(), ContentType.Application.Json, HttpStatusCode.BadRequest)
                                return@post
                            }
                            val stream = request["stream"]?.jsonPrimitive?.booleanOrNull == true
                            if (stream) {
                                call.respondTextWriter(ContentType.parse("text/event-stream")) {
                                    val id = "chatcmpl-" + System.currentTimeMillis()
                                    write("data: " + chunk(id, upstreamModel, """{"role":"assistant"}""", "null") + "\n\n"); flush()
                                    val answer = runCatching {
                                        client.complete(token, prompt, upstreamModel, thinking,
                                            onText = { delta -> write("data: " + chunk(id, upstreamModel, JsonPrimitive(delta).toString(), "null") + "\n\n"); flush() },
                                            onReasoning = { delta -> write("data: " + chunk(id, upstreamModel, JsonObject(mapOf("reasoning_content" to JsonPrimitive(delta))).toString(), "null") + "\n\n"); flush() })
                                    }.getOrElse {
                                        write("data: " + error(it.message ?: "upstream error") + "\n\n")
                                        write("data: [DONE]\n\n"); flush(); return@respondTextWriter
                                    }
                                    write("data: " + chunk(id, upstreamModel, "{}", "\"stop\"") + "\n\n")
                                    write("data: [DONE]\n\n"); flush()
                                }
                            } else {
                                val answer = runCatching { client.complete(token, prompt, upstreamModel, thinking) }.getOrElse {
                                    call.respondText(error(it.message ?: "upstream error").toString(), ContentType.Application.Json, HttpStatusCode.BadGateway)
                                    return@post
                                }
                                val message = buildJsonObject {
                                    put("role", "assistant"); put("content", answer.text)
                                    if (answer.reasoning.isNotEmpty()) put("reasoning_content", answer.reasoning)
                                }
                                val response = buildJsonObject {
                                    put("id", "chatcmpl-" + System.currentTimeMillis())
                                    put("object", "chat.completion"); put("created", System.currentTimeMillis() / 1000)
                                    put("model", upstreamModel)
                                    put("choices", buildJsonArray { add(buildJsonObject { put("index", 0); put("message", message); put("finish_reason", "stop") }) })
                                    put("usage", buildJsonObject { put("prompt_tokens", 0); put("completion_tokens", 0); put("total_tokens", 0) })
                                }
                                call.respondText(response.toString(), ContentType.Application.Json)
                            }
                        }
                    }
                }.start(wait = false)
            }.onFailure { android.util.Log.e("HybridServer", "start failed", it) }
        }
    }

    private fun messagesToPrompt(messages: JsonArray?): String {
        if (messages.isNullOrEmpty()) return ""
        return messages.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val role = obj["role"]?.jsonPrimitive?.content ?: "user"
            val content = obj["content"]?.let { node ->
                when (node) {
                    is JsonPrimitive -> node.content
                    is JsonArray -> node.joinToString("") { part ->
                        val p = part as? JsonObject
                        p?.get("text")?.jsonPrimitive?.content ?: ""
                    }
                    else -> ""
                }
            }.orEmpty()
            when (role) {
                "system" -> "[SYSTEM] $content"
                "assistant" -> "[ASSISTANT] $content"
                "tool" -> "[TOOL OUTPUT] $content"
                else -> content
            }
        }.filter { it.isNotBlank() }.joinToString("\n\n")
    }

    private fun chunk(id: String, model: String, delta: String, finish: String) =
        buildJsonObject {
            put("id", id); put("object", "chat.completion.chunk")
            put("created", System.currentTimeMillis() / 1000); put("model", model)
            put("choices", buildJsonArray { add(buildJsonObject {
                put("index", 0); put("delta", runCatching { Json.parseToJsonElement(delta) }.getOrDefault(JsonObject(emptyMap())))
                put("finish_reason", runCatching { Json.parseToJsonElement(finish) }.getOrDefault(JsonNull))
            }) })
        }.toString()

    private fun error(message: String) = buildJsonObject {
        put("error", buildJsonObject { put("message", message); put("type", "server_error") })
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "DeepSeek local server", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    private fun notification(): Notification {
        val open = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("DeepSeek local server")
            .setContentText("Listening on 127.0.0.1:$PORT")
            .setOngoing(true).setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open).build()
    }

    override fun onDestroy() {
        runCatching { server?.stop(500, 1000) }
        server = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val PORT = 8788
        private const val CHANNEL = "hybrid_local_server"
        private const val NOTIFICATION_ID = 8788
        fun start(context: Context) {
            context.startForegroundService(Intent(context, HybridServerService::class.java))
        }
    }
}
