package com.ft.forma.entity.coach;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One message of a {@link CoachConversation}. role is "user" or "coach". responseType is TEXT,
 * WORKOUT_PLAN or NUTRITION_PLAN. For a structured answer, content is the readable text version
 * and payloadJson is the server-validated data (never the raw model output).
 *
 * clientMessageId (optional, sent by the app) makes a retried request safe: the same id in the same
 * conversation never creates a second user message. replyToSeq links a coach message to the user
 * message it answers, so one user message can never get two answers.
 */
@Entity
@Table(
        name = "coach_message",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_coach_msg_conv_seq", columnNames = {"conversation_id", "seq"}),
                @UniqueConstraint(name = "uk_coach_msg_conv_client", columnNames = {"conversation_id", "client_message_id"})
        },
        indexes = @Index(name = "idx_coach_msg_conv_seq", columnList = "conversation_id, seq"))
public class CoachMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "conversation_id", nullable = false)
    private UUID conversationId;

    @Column(name = "seq", nullable = false)
    private long seq;

    @Column(name = "role", length = 16, nullable = false)
    private String role;

    @Column(name = "response_type", length = 24, nullable = false)
    private String responseType;

    @Column(name = "content", columnDefinition = "text", nullable = false)
    private String content;

    @Column(name = "payload_json", columnDefinition = "text")
    private String payloadJson;

    @Column(name = "client_message_id", length = 64)
    private String clientMessageId;

    @Column(name = "reply_to_seq")
    private Long replyToSeq;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected CoachMessage() {}

    public CoachMessage(UUID conversationId, long seq, String role, String responseType, String content,
                        String payloadJson, String clientMessageId, Long replyToSeq, Instant createdAt) {
        this.conversationId = conversationId;
        this.seq = seq;
        this.role = role;
        this.responseType = responseType;
        this.content = content;
        this.payloadJson = payloadJson;
        this.clientMessageId = clientMessageId;
        this.replyToSeq = replyToSeq;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getConversationId() { return conversationId; }
    public long getSeq() { return seq; }
    public String getRole() { return role; }
    public String getResponseType() { return responseType; }
    public String getContent() { return content; }
    public String getPayloadJson() { return payloadJson; }
    public String getClientMessageId() { return clientMessageId; }
    public Long getReplyToSeq() { return replyToSeq; }
    public Instant getCreatedAt() { return createdAt; }
}
