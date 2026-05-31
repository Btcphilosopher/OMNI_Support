package com.example.api

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.data.*
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

// --- Models for Gemini API ---

data class GeminiTextPart(val text: String)
data class GeminiContent(val parts: List<GeminiTextPart>)
data class GeminiRequest(val contents: List<GeminiContent>)

class SupportBackendSimulator(
    private val repository: SupportRepository,
    private val context: Context
) {
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Simulated WebSocket Event Bus
    private val _webSocketEvents = MutableSharedFlow<String>(extraBufferCapacity = 100)
    val webSocketEvents: SharedFlow<String> = _webSocketEvents

    // Static Agent Database
    val availableAgents = listOf(
        Agent("Sarah Jones", "Billing Specialist", "billing", "Active", "sarah_avatar"),
        Agent("Jake Carter", "Senior Infrastructure Engineer", "engineering", "Active", "jake_avatar"),
        Agent("Alex Rivera", "Tier-1 General Agent", "general", "Active", "alex_avatar")
    )

    // Moshi Setup
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // Initialize Default Tenant to demo of Company Setup
    init {
        coroutineScope.launch {
            val exTenant = repository.getTenant("company_123")
            if (exTenant == null) {
                repository.insertTenant(
                    TenantEntity(
                        id = "company_123",
                        name = "Acme Premium Store",
                        primaryColor = "#0F172A", // Dark Slate Blue
                        welcomeMessage = "Welcome to Acme Premium Support! Select a topic and chat with our real-time team.",
                        offlineCaptureEmail = "support@acme.com"
                    )
                )
            }
        }
    }

    // --- API SECTION (SIMULATED ENDPOINTS) ---

    /**
     * POST /api/v1/chat/start
     * Creates new conversation session and initiates the Routing Engine
     */
    suspend fun startConversation(
        tenantId: String,
        visitorName: String,
        visitorCountry: String,
        visitorPage: String,
        queryCategory: String,
        priority: String
    ): ConversationEntity = withContext(Dispatchers.IO) {
        val convId = "CONV-" + UUID.randomUUID().toString().take(6).uppercase()
        
        // SLA Escalation level upgrade for billing with HIGH/URGENT levels
        val selectedPriority = if (queryCategory == "billing" && (priority == "MEDIUM" || priority == "HIGH")) {
            "URGENT" // Auto-SLA Escalation
        } else {
            priority
        }

        // Automatic routing to specialized agents
        val assignedAgent = routeConversation(queryCategory)

        val conversation = ConversationEntity(
            id = convId,
            tenantId = tenantId,
            visitorName = visitorName,
            visitorCountry = visitorCountry,
            visitorPage = visitorPage,
            status = "OPEN",
            agentId = assignedAgent?.name,
            queryCategory = queryCategory,
            priority = selectedPriority,
            typingState = "NONE"
        )
        
        repository.insertConversation(conversation)
        
        // Insert System Greeting Messaging
        val tenant = repository.getTenant(tenantId)
        val greetingText = tenant?.welcomeMessage ?: "Welcome! An agent has been assigned."
        
        repository.insertMessage(
            MessageEntity(
                conversationId = convId,
                senderType = "SYSTEM",
                content = "Conversation established. Automatically routed to Support Queue: [$queryCategory]. Assigned Agent: ${assignedAgent?.name ?: "Support Bot"}.",
                attachmentUrl = null,
                isRead = false
            )
        )

        repository.insertMessage(
            MessageEntity(
                conversationId = convId,
                senderType = "AGENT",
                content = greetingText,
                attachmentUrl = null,
                isRead = false
            )
        )

        // Queue visual web socket notification callback
        publishEvent("NEW_CONVERSATION:$convId")

        // If routed to agent, simulate the agent checking and sending read receipts/replies
        if (assignedAgent != null) {
            simulateAgentReceiptTimeline(convId, assignedAgent.name)
        }

        conversation
    }

    /**
     * POST /api/v1/chat/send
     * Sends message, updates reading status, triggers webhook notifications & bot loop
     */
    suspend fun sendMessage(
        conversationId: String,
        senderType: String,
        content: String,
        attachmentUrl: String? = null
    ): MessageEntity = withContext(Dispatchers.IO) {
        val message = MessageEntity(
            conversationId = conversationId,
            senderType = senderType,
            content = content,
            attachmentUrl = attachmentUrl,
            isRead = false
        )
        repository.insertMessage(message)

        // Mark incoming messages as read depending on who is talking
        if (senderType == "USER") {
            repository.markMessagesAsRead(conversationId, "USER")
            publishEvent("USER_TYPING:STOP:$conversationId")
            
            // Trigger automatic conversation status back to OPEN
            val conv = repository.getConversation(conversationId)
            if (conv != null && conv.status == "PENDING") {
                repository.updateConversation(conv.copy(status = "OPEN"))
            }

            // Simulate Agent typing and replying if conversation is active
            if (conv != null && conv.agentId != null) {
                simulateAgentReplyDelay(conversationId, conv.agentId)
            }
        } else if (senderType == "AGENT") {
            repository.markMessagesAsRead(conversationId, "AGENT")
            publishEvent("AGENT_TYPING:STOP:$conversationId")
            
            // Trigger conversation status update to PENDING
            val conv = repository.getConversation(conversationId)
            if (conv != null && conv.status == "OPEN") {
                repository.updateConversation(conv.copy(status = "PENDING"))
            }
        }

        publishEvent("NEW_MESSAGE:$conversationId")
        message
    }

    /**
     * POST /api/v1/tickets/create
     * Promotes a conversation into a ticket with priority levels & SLA deadline timer tracking
     */
    suspend fun promoteToTicket(
        conversationId: String,
        title: String,
        sku: String = "GEN-01"
    ): TicketEntity = withContext(Dispatchers.IO) {
        val ticketId = "TCK-" + UUID.randomUUID().toString().take(5).uppercase()
        val conv = repository.getConversation(conversationId)
        
        // Define SLA timing based on priority (low: 24h, high: 2h, urgent: 30m)
        val slaOffsetMs = when (conv?.priority) {
            "URGENT" -> 15 * 60 * 1000L // 15 mins
            "HIGH" -> 60 * 60 * 1000L // 1 hour
            "MEDIUM" -> 4 * 60 * 60 * 1000L // 4 hours
            else -> 12 * 60 * 60 * 1000L // 12 hours
        }
        val targetDeadline = System.currentTimeMillis() + slaOffsetMs

        val ticket = TicketEntity(
            id = ticketId,
            conversationId = conversationId,
            title = title,
            status = "OPEN",
            slaDeadline = targetDeadline,
            escalatedTo = null,
            billingImpact = (conv?.queryCategory == "billing")
        )

        repository.insertTicket(ticket)

        // Notify Conversation as system message
        repository.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                senderType = "SYSTEM",
                content = "Conversation translated into Support Ticket [$ticketId]. Assigned SLA resolution timer: ${if (conv?.priority == "URGENT") "15 Minutes" else "1 Hour"} .",
                attachmentUrl = null,
                isRead = false
            )
        )

        publishEvent("TICKET_CREATED:$ticketId")
        ticket
    }

    /**
     * POST /api/v1/chat/recommend (AI ASSIST HOOK)
     * Calls Gemini-3.5-flash to analyze the conversation state and draft a suggested agent response
     */
    suspend fun getAIChatRecommendation(conversationId: String): String = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isEmpty() || apiKey == "MY_GEMINI_API_KEY") {
            return@withContext "AI Assist: Please set your GEMINI_API_KEY in the AI Studio Secrets panel."
        }

        val messages = repository.getMessagesList(conversationId)
        if (messages.isEmpty()) {
            return@withContext "Wait, there are no messages in this conversation."
        }

        // Build a concise prompt context
        val contextPrompt = StringBuilder()
        contextPrompt.append("You are an expert customer service co-pilot. ")
        contextPrompt.append("Review the following chat dialogue between the CUSTOMER (USER) and our AGENT. ")
        contextPrompt.append("Draft a helpful, highly professional, polite, and actionable single-sentence reply for the AGENT. ")
        contextPrompt.append("Keep the tone professional and warm. Avoid extra commentary. Return ONLY the reply text.\n\nDialog history:\n")

        for (m in messages.takeLast(10)) {
            val sender = when(m.senderType) {
                "USER" -> "CUSTOMER"
                "AGENT" -> "AGENT"
                else -> "SYSTEM MESSAGE"
            }
            contextPrompt.append("$sender: ${m.content}\n")
        }
        contextPrompt.append("\nAGENT DRAFT:")

        try {
            // Retrofit-style manual call via OkHttp for perfect control
            val modelName = "gemini-3.5-flash"
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"

            val payloadJson = """
                {
                  "contents": [
                    {
                      "parts": [
                        { "text": "${escapeJsonString(contextPrompt.toString())}" }
                      ]
                    }
                  ]
                }
            """.trimIndent()

            val mediaType = "application/json".toMediaType()
            val requestBody = payloadJson.toRequestBody(mediaType)
            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .addHeader("Content-Type", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorMsg = response.body?.string() ?: "Unknown API Error"
                    Log.e("GeminiService", "API call failed with response error: $errorMsg")
                    return@withContext "Error: Gemini call failed with status ${response.code}."
                }

                val bodyText = response.body?.string()
                if (bodyText != null) {
                    // Quick resilient substring matching to extract the text block without heavy schema issues
                    val textStartMarker = "\"text\": \""
                    val textIndex = bodyText.indexOf(textStartMarker)
                    if (textIndex != -1) {
                        val start = textIndex + textStartMarker.length
                        val tempEnd = bodyText.indexOf("\"", start)
                        if (tempEnd != -1) {
                            val rawText = bodyText.substring(start, tempEnd)
                            return@withContext unescapeJsonString(rawText)
                        }
                    }
                    return@withContext "AI drafted support reply successfully, but formatting parsed empty. Let's try again!"
                }
            }
        } catch (e: IOException) {
            Log.e("GeminiService", "Network Exception: ${e.message}")
            return@withContext "Network Timeout: Could not retrieve AI assist. Check internet settings."
        } catch (e: Exception) {
            Log.e("GeminiService", "Exception: ${e.message}")
            return@withContext "AI Assist is currently offline: ${e.localizedMessage}"
        }

        "Hello, we have received your request and our support desk is looking into this query right away!"
    }


    // --- BACKEND PRIVATE FLOW HELPERS ---

    private suspend fun publishEvent(event: String) {
        _webSocketEvents.emit(event)
    }

    /**
     * Conversation Routing Engine (Multi-Agent Support Routing logic)
     */
    private fun routeConversation(category: String): Agent? {
        // Technical queries route to jake, billing to sarah, otherwise alex or fallback
        return when (category) {
            "billing" -> availableAgents.firstOrNull { it.skills == "billing" }
            "engineering" -> availableAgents.firstOrNull { it.skills == "engineering" }
            else -> availableAgents.firstOrNull { it.skills == "general" }
        }
    }

    private fun simulateAgentReceiptTimeline(convId: String, agentName: String) {
        coroutineScope.launch {
            delay(800) // delivery latency < 200ms of state, read mark after 800ms
            val conv = repository.getConversation(convId)
            if (conv != null) {
                publishEvent("AGENT_READ:$convId")
            }
        }
    }

    private fun simulateAgentReplyDelay(convId: String, agentName: String) {
        coroutineScope.launch {
            // Wait 2 seconds, simulate agent starts typing, wait 3 seconds, simulate agent sends reply
            delay(1500)
            val conv = repository.getConversation(convId) ?: return@launch
            if (conv.status == "OPEN") {
                repository.updateConversation(conv.copy(typingState = "AGENT"))
                publishEvent("AGENT_TYPING:START:$convId")
                
                delay(2200)
                
                val currentConv = repository.getConversation(convId) ?: return@launch
                repository.updateConversation(currentConv.copy(typingState = "NONE"))
                
                // Fetch user last message to provide interactive contextual response simulation
                val messages = repository.getMessagesList(convId)
                val userLastContent = messages.lastOrNull { m -> m.senderType == "USER" }?.content?.lowercase() ?: ""
                
                val botReply = when {
                    userLastContent.contains("billing") || userLastContent.contains("invoice") || userLastContent.contains("charged") -> {
                        "Understood. I have accessed your subscription logs. Please upload a copy of your billing invoice, and I can execute a partial refund if there was an overlap error."
                    }
                    userLastContent.contains("error") || userLastContent.contains("bug") || userLastContent.contains("broken") || userLastContent.contains("api") -> {
                        "This looks like an API transport conflict. I am inspecting the network tracer log for $convId right now. Could you capture a console screenshot so I can verify the error code?"
                    }
                    userLastContent.contains("hello") || userLastContent.contains("hi") || userLastContent.contains("hey") -> {
                        "Hello! Happy to assist you today. What can I do to help verify your setup or answer support queries?"
                    }
                    else -> {
                        "Thank you for sharing that context. I have captured this description on our active workspace tracker. A technical representative has been delegated to review this right away."
                    }
                }

                repository.insertMessage(
                    MessageEntity(
                        conversationId = convId,
                        senderType = "AGENT",
                        content = botReply,
                        attachmentUrl = null,
                        isRead = false
                    )
                )

                // Route status to PENDING since agent replied
                repository.updateConversation(currentConv.copy(status = "PENDING", typingState = "NONE"))
                publishEvent("NEW_MESSAGE:$convId")
            }
        }
    }

    private fun escapeJsonString(s: String): String {
        return s.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }

    private fun unescapeJsonString(s: String): String {
        return s.replace("\\n", "\n")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }
}

// Immutable Agent definition
data class Agent(
    val name: String,
    val title: String,
    val skills: String, // billing, engineering, general
    val status: String,
    val avatar: String
)
