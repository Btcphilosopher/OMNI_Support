package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.api.Agent
import com.example.api.SupportBackendSimulator
import com.example.data.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

class SupportViewModel(application: Application) : AndroidViewModel(application) {

    private val database = SupportDatabase.getDatabase(application)
    private val dao = database.supportDao()
    val repository = SupportRepository(dao)
    val simulator = SupportBackendSimulator(repository, application)

    // --- State Observables mapped from Room Reactive Flows ---

    val conversationsState: StateFlow<List<ConversationEntity>> = repository.allConversations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val ticketsState: StateFlow<List<TicketEntity>> = repository.allTickets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tenantsState: StateFlow<List<TenantEntity>> = repository.allTenants
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // --- Screen UI State ---

    // Selected Tenant config
    private val _selectedTenantId = MutableStateFlow("company_123")
    val selectedTenantId: StateFlow<String> = _selectedTenantId

    val currentTenant: StateFlow<TenantEntity?> = _selectedTenantId.flatMapLatest { id ->
        repository.allTenants.map { list -> list.firstOrNull { it.id == id } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // WebSocket / Real-time Notification Logs
    private val _websocketLogs = MutableStateFlow<List<String>>(
        listOf("SYS: WebSocket socket established on port 8080 (wss://api.omnisupport.io/v1/chat/stream)")
    )
    val websocketLogs: StateFlow<List<String>> = _websocketLogs

    // Connected Session for the Widget emulator
    private val _activeWidgetConversationId = MutableStateFlow<String?>(null)
    val activeWidgetConversationId: StateFlow<String?> = _activeWidgetConversationId

    val widgetMessages: StateFlow<List<MessageEntity>> = _activeWidgetConversationId.flatMapLatest { convId ->
        if (convId == null) flowOf(emptyList())
        else repository.getMessages(convId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeWidgetConversation: StateFlow<ConversationEntity?> = _activeWidgetConversationId.flatMapLatest { convId ->
        if (convId == null) flowOf(null)
        else repository.allConversations.map { list -> list.firstOrNull { it.id == convId } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Focused Conversation in the Agent Console
    private val _selectedAgentConversationId = MutableStateFlow<String?>(null)
    val selectedAgentConversationId: StateFlow<String?> = _selectedAgentConversationId

    val agentMessages: StateFlow<List<MessageEntity>> = _selectedAgentConversationId.flatMapLatest { convId ->
        if (convId == null) flowOf(emptyList())
        else repository.getMessages(convId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedAgentConversation: StateFlow<ConversationEntity?> = _selectedAgentConversationId.flatMapLatest { convId ->
        if (convId == null) flowOf(null)
        else repository.allConversations.map { list -> list.firstOrNull { it.id == convId } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Focused Ticket connected to Conversation
    val focusedTicket: StateFlow<TicketEntity?> = _selectedAgentConversationId.flatMapLatest { convId ->
        if (convId == null) flowOf(null)
        else repository.allTickets.map { list -> list.firstOrNull { it.conversationId == convId } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // AI suggestion response state
    private val _aiRecommendation = MutableStateFlow<String>("")
    val aiRecommendation: StateFlow<String> = _aiRecommendation

    private val _isAiLoading = MutableStateFlow(false)
    val isAiLoading: StateFlow<Boolean> = _isAiLoading

    // Form states for Widget Simulation setup
    var clientNameInput = MutableStateFlow("John Doe")
    var clientCategoryChoice = MutableStateFlow("general") // general, billing, engineering, sales
    var clientPriorityChoice = MutableStateFlow("MEDIUM") // LOW, MEDIUM, HIGH, URGENT
    var clientMessageInput = MutableStateFlow("")

    // Agent Response inputs
    var agentReplyText = MutableStateFlow("")

    // Developer Setup fields
    var devTenantId = MutableStateFlow("company_123")
    var devTenantName = MutableStateFlow("Acme Premium Store")
    var devWelcomeMessage = MutableStateFlow("Welcome to Acme Premium Support! Select a topic and chat with our real-time team.")
    var devOfflineCapturedEmail = MutableStateFlow("support@acme.com")
    var devColorChoice = MutableStateFlow("#06B6D4")

    init {
        // Collect server-side events from simulator event-bus and print in logs console
        viewModelScope.launch {
            simulator.webSocketEvents.collect { event ->
                val parts = event.split(":")
                val action = parts.getOrNull(0) ?: ""
                val payload = parts.getOrNull(1) ?: ""
                
                val logText = when (action) {
                    "NEW_CONVERSATION" -> "API: POST /api/v1/chat/start -> Created conversation session $payload [routed]"
                    "NEW_MESSAGE" -> "WSS: Message frame uploaded for $payload -> Delivery success < 50ms"
                    "AGENT_READ" -> "WSS: Read receipt frame received -> Marked conversation $payload as read by Agent"
                    "AGENT_TYPING" -> {
                        val state = parts.getOrNull(1) ?: "STOP"
                        val id = parts.getOrNull(2) ?: ""
                        "WSS: Typing event frame received [AG-03] State: $state in $id"
                    }
                    "TICKET_CREATED" -> "API: POST /api/v1/tickets/create -> Created support CRM record $payload"
                    else -> "EVT: WebSocket Frame: $event"
                }
                
                val current = _websocketLogs.value.toMutableList()
                current.add(0, logText) // prepends to see latest on top
                _websocketLogs.value = current.take(60) // cap to 60 items
            }
        }
    }

    // --- USER / CUSTOMER INTERACTIONS ---

    /**
     * Executes POST /api/v1/chat/start from the Widget client
     */
    fun startWidgetChat() {
        val visitorName = clientNameInput.value.ifBlank { "Anonymous Visitor" }
        viewModelScope.launch {
            val conv = simulator.startConversation(
                tenantId = _selectedTenantId.value,
                visitorName = visitorName,
                visitorCountry = "United Kingdom 🇬🇧",
                visitorPage = "https://acmeshop.com/checkout?item=premium",
                queryCategory = clientCategoryChoice.value,
                priority = clientPriorityChoice.value
            )
            _activeWidgetConversationId.value = conv.id
            
            // Set first agent selected if focused is currently empty
            if (_selectedAgentConversationId.value == null) {
                _selectedAgentConversationId.value = conv.id
            }
        }
    }

    /**
     * Executes POST /api/v1/chat/send from the Widget client
     */
    fun sendWidgetMessage() {
        val convId = _activeWidgetConversationId.value ?: return
        val text = clientMessageInput.value
        if (text.isBlank()) return

        clientMessageInput.value = ""
        viewModelScope.launch {
            simulator.sendMessage(
                conversationId = convId,
                senderType = "USER",
                content = text
            )
        }
    }

    /**
     * Simulates client uploading mockup photo or log receipt snippet
     */
    fun sendWidgetAttachment(fileName: String) {
        val convId = _activeWidgetConversationId.value ?: return
        viewModelScope.launch {
            val mockS3Url = "https://s3.amazonaws.com/omnisupport-attachments/$convId/${UUID.randomUUID().toString().take(6)}_$fileName"
            
            simulator.sendMessage(
                conversationId = convId,
                senderType = "SYSTEM",
                content = "Uploading custom attachment: '$fileName' into secure storage bucket..."
            )
            
            simulator.sendMessage(
                conversationId = convId,
                senderType = "USER",
                content = "Shared log screenshot: [$fileName]",
                attachmentUrl = mockS3Url
            )
        }
    }

    // --- AGENT ACTIONS (CONSOLE END) ---

    fun selectAgentConversation(convId: String) {
        _selectedAgentConversationId.value = convId
        _aiRecommendation.value = ""
        viewModelScope.launch {
            // Mark all customer messages as read when agent views conversation
            repository.markMessagesAsRead(convId, "AGENT")
        }
    }

    /**
     * Executes POST /api/v1/chat/send from agent console
     */
    fun sendAgentReply(textOverride: String? = null) {
        val convId = _selectedAgentConversationId.value ?: return
        val content = textOverride ?: agentReplyText.value
        if (content.isBlank()) return

        if (textOverride == null) {
            agentReplyText.value = ""
            _aiRecommendation.value = ""
        }
        
        viewModelScope.launch {
            simulator.sendMessage(
                conversationId = convId,
                senderType = "AGENT",
                content = content
            )
        }
    }

    /**
     * Promotes active dialog session into an official Ticket
     */
    fun promoteActiveConversationToTicket(title: String) {
        val convId = _selectedAgentConversationId.value ?: return
        viewModelScope.launch {
            simulator.promoteToTicket(convId, title)
        }
    }

    /**
     * Resolves an ongoing ticket
     */
    fun resolveTicket(ticketId: String) {
        viewModelScope.launch {
            val ticket = ticketsState.value.firstOrNull { it.id == ticketId } ?: return@launch
            val updated = ticket.copy(status = "RESOLVED")
            repository.updateTicket(updated)

            // Update conversation to RESOLVED as well
            val conv = repository.getConversation(ticket.conversationId)
            if (conv != null) {
                repository.updateConversation(conv.copy(status = "RESOLVED"))
                
                // Add System resolution note
                repository.insertMessage(
                    MessageEntity(
                        conversationId = conv.id,
                        senderType = "SYSTEM",
                        content = "This Support Ticket [$ticketId] andConversation session has been marked as RESOLVED by the Agent.",
                        attachmentUrl = null,
                        isRead = false
                    )
                )
                
                simulator.sendMessage(
                    conversationId = conv.id,
                    senderType = "SYSTEM",
                    content = "Session archived. Thank you for using Acme Customer Support. Feedback survey transmitted."
                )
            }
        }
    }

    /**
     * Manually escalate ticket to specialized systems (finance/engineering)
     */
    fun escalateTicket(ticketId: String, system: String) {
        viewModelScope.launch {
            val ticket = ticketsState.value.firstOrNull { it.id == ticketId } ?: return@launch
            val updated = ticket.copy(status = "ESCALATED", escalatedTo = system)
            repository.updateTicket(updated)

            // Notify Conversation
            repository.insertMessage(
                MessageEntity(
                    conversationId = ticket.conversationId,
                    senderType = "SYSTEM",
                    content = "SLA Escalation level breached. Supported Ticket elevated to: [HQ Engineering / Team ${system.uppercase()}]",
                    attachmentUrl = null,
                    isRead = false
                )
            )
        }
    }

    /**
     * Asks Gemini AI to draft a suggested support reply
     */
    fun triggerAiRecommendation() {
        val convId = _selectedAgentConversationId.value ?: return
        viewModelScope.launch {
            _isAiLoading.value = true
            _aiRecommendation.value = "AI Co-Pilot is analyzing history..."
            val recommendation = simulator.getAIChatRecommendation(convId)
            _aiRecommendation.value = recommendation
            _isAiLoading.value = false
        }
    }

    // --- DEVELOPER / TENANT MANIPULATION ---

    /**
     * Registers a new tenant profile or updates existing setup
     */
    fun saveTenantSettings() {
        val id = devTenantId.value.ifBlank { "tenant_default" }
        viewModelScope.launch {
            val tenant = TenantEntity(
                id = id,
                name = devTenantName.value.ifBlank { "Brand New Tenant" },
                primaryColor = devColorChoice.value,
                welcomeMessage = devWelcomeMessage.value.ifBlank { "Custom greeting widget message" },
                offlineCaptureEmail = devOfflineCapturedEmail.value.ifBlank { "support@tenant.io" }
            )
            repository.insertTenant(tenant)
            _selectedTenantId.value = id
            
            val logText = "API: POST /api/v1/widget/init -> Formulated tenant schema profile [id: $id]"
            val current = _websocketLogs.value.toMutableList()
            current.add(0, logText)
            _websocketLogs.value = current.take(60)
        }
    }

    fun deleteSelectedConversation(convId: String) {
        viewModelScope.launch {
            repository.deleteConversation(convId)
            if (_selectedAgentConversationId.value == convId) {
                _selectedAgentConversationId.value = null
            }
            if (_activeWidgetConversationId.value == convId) {
                _activeWidgetConversationId.value = null
            }
        }
    }
}
