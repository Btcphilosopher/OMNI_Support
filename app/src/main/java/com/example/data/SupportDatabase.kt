package com.example.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

// --- Room Entities ---

@Entity(tableName = "tenants")
data class TenantEntity(
    @PrimaryKey val id: String,
    val name: String,
    val primaryColor: String,
    val welcomeMessage: String,
    val offlineCaptureEmail: String
)

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val tenantId: String,
    val visitorName: String,
    val visitorCountry: String,
    val visitorPage: String,
    val status: String, // OPEN, PENDING, RESOLVED, CLOSED
    val agentId: String?,
    val queryCategory: String, // billing, engineering, sales, general
    val priority: String, // LOW, MEDIUM, HIGH, URGENT
    val typingState: String = "NONE", // NONE, VISITOR, AGENT
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val conversationId: String,
    val senderType: String, // USER, AGENT, SYSTEM
    val content: String,
    val attachmentUrl: String?,
    val isRead: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "tickets")
data class TicketEntity(
    @PrimaryKey val id: String, // e.g. TCK-10392
    val conversationId: String,
    val title: String,
    val status: String, // OPEN, ESCALATED, RESOLVED
    val slaDeadline: Long, // timestamp
    val escalatedTo: String?, // engineering, finance, admin
    val billingImpact: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

// --- Data Access Objects (DAO) ---

@Dao
interface SupportDao {
    // Tenants
    @Query("SELECT * FROM tenants WHERE id = :id")
    suspend fun getTenantById(id: String): TenantEntity?

    @Query("SELECT * FROM tenants")
    fun getAllTenantsFlow(): Flow<List<TenantEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTenant(tenant: TenantEntity)

    // Conversations
    @Query("SELECT * FROM conversations ORDER BY createdAt DESC")
    fun getAllConversationsFlow(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE tenantId = :tenantId ORDER BY createdAt DESC")
    fun getConversationsByTenantFlow(tenantId: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversationById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity)

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    // Messages
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun getMessagesForConversationFlow(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    suspend fun getMessagesForConversation(conversationId: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Query("UPDATE messages SET isRead = 1 WHERE conversationId = :conversationId AND senderType != :excludeSender")
    suspend fun markMessagesAsRead(conversationId: String, excludeSender: String)

    // Tickets
    @Query("SELECT * FROM tickets ORDER BY createdAt DESC")
    fun getAllTicketsFlow(): Flow<List<TicketEntity>>

    @Query("SELECT * FROM tickets WHERE conversationId = :conversationId")
    suspend fun getTicketByConversationId(conversationId: String): TicketEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTicket(ticket: TicketEntity)

    @Update
    suspend fun updateTicket(ticket: TicketEntity)
}

// --- Database Configuration ---

@Database(
    entities = [
        TenantEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        TicketEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SupportDatabase : RoomDatabase() {
    abstract fun supportDao(): SupportDao

    companion object {
        @Volatile
        private var INSTANCE: SupportDatabase? = null

        fun getDatabase(context: Context): SupportDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    SupportDatabase::class.java,
                    "omni_support_db"
                )
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
