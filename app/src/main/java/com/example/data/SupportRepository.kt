package com.example.data

import kotlinx.coroutines.flow.Flow

class SupportRepository(private val dao: SupportDao) {

    // Tenants
    val allTenants: Flow<List<TenantEntity>> = dao.getAllTenantsFlow()

    suspend fun getTenant(id: String): TenantEntity? {
        return dao.getTenantById(id)
    }

    suspend fun insertTenant(tenant: TenantEntity) {
        dao.insertTenant(tenant)
    }

    // Conversations
    val allConversations: Flow<List<ConversationEntity>> = dao.getAllConversationsFlow()

    fun getConversationsByTenant(tenantId: String): Flow<List<ConversationEntity>> {
        return dao.getConversationsByTenantFlow(tenantId)
    }

    suspend fun getConversation(id: String): ConversationEntity? {
        return dao.getConversationById(id)
    }

    suspend fun insertConversation(conversation: ConversationEntity) {
        dao.insertConversation(conversation)
    }

    suspend fun updateConversation(conversation: ConversationEntity) {
        dao.updateConversation(conversation)
    }

    suspend fun deleteConversation(id: String) {
        dao.deleteConversation(id)
    }

    // Messages
    fun getMessages(conversationId: String): Flow<List<MessageEntity>> {
        return dao.getMessagesForConversationFlow(conversationId)
    }

    suspend fun getMessagesList(conversationId: String): List<MessageEntity> {
        return dao.getMessagesForConversation(conversationId)
    }

    suspend fun insertMessage(message: MessageEntity) {
        dao.insertMessage(message)
    }

    suspend fun markMessagesAsRead(conversationId: String, excludeSender: String) {
        dao.markMessagesAsRead(conversationId, excludeSender)
    }

    // Tickets
    val allTickets: Flow<List<TicketEntity>> = dao.getAllTicketsFlow()

    suspend fun getTicketByConversationId(conversationId: String): TicketEntity? {
        return dao.getTicketByConversationId(conversationId)
    }

    suspend fun insertTicket(ticket: TicketEntity) {
        dao.insertTicket(ticket)
    }

    suspend fun updateTicket(ticket: TicketEntity) {
        dao.updateTicket(ticket)
    }
}
