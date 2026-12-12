package com.ft.forma.service;

import com.ft.forma.entity.coach.CoachConversation;
import com.ft.forma.entity.coach.CoachMessage;
import com.ft.forma.repository.coach.CoachConversationRepository;
import com.ft.forma.repository.coach.CoachMessageRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * All database work of the persistent coach, in short transactions. The AI call is never made
 * inside one of these (no connection is held while a provider answers).
 *
 * Ownership: every method takes the user id and looks the conversation up WITH it, so someone
 * else's conversation looks exactly like one that does not exist (404). The user id always comes
 * from the JWT, never from the request.
 */
@Component
public class CoachConversationStore {

    static final String NOT_FOUND = "Conversation not found.";
    private static final int PROMPT_WINDOW = 60;

    /** A message page, newest part of the conversation first-fetched but returned oldest-first. */
    public record MessagePage(List<CoachMessage> messages, boolean hasMore) {}

    /** summary + the messages the summary does not cover yet. */
    public record Context(String summary, long throughSeq, long unsummarizedCount, List<CoachMessage> messages) {}

    /** created = false means an answer for that user message already existed and was returned instead. */
    public record AppendedReply(CoachMessage message, boolean created) {}

    private final CoachConversationRepository conversations;
    private final CoachMessageRepository messages;
    private final int maxMessages;

    public CoachConversationStore(
            CoachConversationRepository conversations,
            CoachMessageRepository messages,
            @Value("${coach.conversation.max-messages:500}") int maxMessages
    ) {
        this.conversations = conversations;
        this.messages = messages;
        this.maxMessages = Math.max(2, maxMessages);
    }

    // ---------------------------------------------------------------- conversations

    @Transactional
    public CoachConversation create(UUID userId, String title) {
        return conversations.save(new CoachConversation(userId, clean(title, 120), Instant.now()));
    }

    @Transactional(readOnly = true)
    public CoachConversation requireOwned(UUID userId, UUID conversationId) {
        return conversations.findByIdAndUserId(conversationId, userId).orElseThrow(CoachConversationStore::notFound);
    }

    @Transactional(readOnly = true)
    public List<CoachConversation> list(UUID userId, boolean archived, int page, int size) {
        int s = Math.min(50, Math.max(1, size));
        int p = Math.max(0, page);
        return conversations.findByUserIdAndArchivedOrderByUpdatedAtDesc(userId, archived, PageRequest.of(p, s));
    }

    @Transactional
    public CoachConversation setArchived(UUID userId, UUID conversationId, boolean archived) {
        CoachConversation c = conversations.findByIdAndUserId(conversationId, userId)
                .orElseThrow(CoachConversationStore::notFound);
        c.setArchived(archived);
        c.setUpdatedAt(Instant.now());
        return c;
    }

    @Transactional
    public void delete(UUID userId, UUID conversationId) {
        CoachConversation c = conversations.findByIdAndUserId(conversationId, userId)
                .orElseThrow(CoachConversationStore::notFound);
        messages.deleteAllByConversation(c.getId());
        conversations.delete(c);
    }

    // ---------------------------------------------------------------- messages

    /** Up to limit (1..50) messages older than "before" (or the newest ones), returned oldest-first. */
    @Transactional(readOnly = true)
    public MessagePage page(UUID userId, UUID conversationId, Long before, int limit) {
        CoachConversation c = requireOwned(userId, conversationId);
        int l = Math.min(50, Math.max(1, limit));
        List<CoachMessage> desc = before == null
                ? messages.findByConversationIdOrderBySeqDesc(c.getId(), PageRequest.of(0, l + 1))
                : messages.findByConversationIdAndSeqLessThanOrderBySeqDesc(c.getId(), before, PageRequest.of(0, l + 1));
        boolean hasMore = desc.size() > l;
        List<CoachMessage> out = new ArrayList<>(hasMore ? desc.subList(0, l) : desc);
        Collections.reverse(out);
        return new MessagePage(out, hasMore);
    }

    /** The answer already stored for a retried request, if there is one. */
    @Transactional(readOnly = true)
    public Optional<CoachMessage> findReply(UUID userId, UUID conversationId, String clientMessageId) {
        CoachConversation c = requireOwned(userId, conversationId);
        return messages.findByConversationIdAndClientMessageId(c.getId(), clientMessageId)
                .flatMap(m -> messages.findFirstByConversationIdAndReplyToSeq(c.getId(), m.getSeq()));
    }

    /**
     * Saves the user's message and returns it. With a clientMessageId that was already saved in
     * this conversation it returns the existing message instead (no duplicate turn).
     * Appends are serialised by a row lock on the conversation.
     */
    @Transactional
    public CoachMessage appendUser(UUID userId, UUID conversationId, String text, String clientMessageId) {
        CoachConversation c = conversations.lockByIdAndUserId(conversationId, userId)
                .orElseThrow(CoachConversationStore::notFound);
        String clientId = clean(clientMessageId, 64);
        if (clientId != null) {
            Optional<CoachMessage> existing = messages.findByConversationIdAndClientMessageId(c.getId(), clientId);
            if (existing.isPresent()) return existing.get();
        }
        if (c.getMessageCount() >= maxMessages) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This conversation is full. Please start a new one.");
        }
        Instant now = Instant.now();
        long seq = c.getLastSeq() + 1;
        CoachMessage m = messages.save(new CoachMessage(
                c.getId(), seq, "user", "TEXT", text, null, clientId, null, now));
        c.setLastSeq(seq);
        c.setMessageCount(c.getMessageCount() + 1);
        c.setUpdatedAt(now);
        if (c.getTitle() == null || c.getTitle().isBlank()) c.setTitle(titleFrom(text));
        return m;
    }

    /** Saves the coach's answer to user message replyToSeq. Never saves two answers to one message. */
    @Transactional
    public AppendedReply appendCoach(UUID userId, UUID conversationId, long replyToSeq,
                                     String responseType, String content, String payloadJson) {
        CoachConversation c = conversations.lockByIdAndUserId(conversationId, userId)
                .orElseThrow(CoachConversationStore::notFound);
        Optional<CoachMessage> existing = messages.findFirstByConversationIdAndReplyToSeq(c.getId(), replyToSeq);
        if (existing.isPresent()) return new AppendedReply(existing.get(), false);

        Instant now = Instant.now();
        long seq = c.getLastSeq() + 1;
        CoachMessage m = messages.save(new CoachMessage(
                c.getId(), seq, "coach", responseType, content, payloadJson, null, replyToSeq, now));
        c.setLastSeq(seq);
        c.setMessageCount(c.getMessageCount() + 1);
        c.setUpdatedAt(now);
        return new AppendedReply(m, true);
    }

    // ---------------------------------------------------------------- context + summary

    /** For the prompt: the summary and the newest messages (at most 60) it does not cover, oldest-first. */
    @Transactional(readOnly = true)
    public Context loadContext(UUID userId, UUID conversationId) {
        CoachConversation c = requireOwned(userId, conversationId);
        List<CoachMessage> desc = messages.findByConversationIdAndSeqGreaterThanOrderBySeqDesc(
                c.getId(), c.getSummaryThroughSeq(), PageRequest.of(0, PROMPT_WINDOW));
        List<CoachMessage> out = new ArrayList<>(desc);
        Collections.reverse(out);
        return new Context(c.getSummary(), c.getSummaryThroughSeq(), c.getLastSeq() - c.getSummaryThroughSeq(), out);
    }

    /** For summarising: the OLDEST messages the summary does not cover (contiguous after the summary). */
    @Transactional(readOnly = true)
    public Context loadForSummary(UUID userId, UUID conversationId, int limit) {
        CoachConversation c = requireOwned(userId, conversationId);
        List<CoachMessage> asc = messages.findByConversationIdAndSeqGreaterThanOrderBySeqAsc(
                c.getId(), c.getSummaryThroughSeq(), PageRequest.of(0, Math.max(1, limit)));
        return new Context(c.getSummary(), c.getSummaryThroughSeq(), c.getLastSeq() - c.getSummaryThroughSeq(),
                new ArrayList<>(asc));
    }

    /** True when stored; false when another request already moved the summary (then this one is dropped). */
    @Transactional
    public boolean applySummary(UUID conversationId, long expectedThrough, long newThrough, String summary) {
        return conversations.applySummary(conversationId, expectedThrough, newThrough, summary) == 1;
    }

    // ---------------------------------------------------------------- helpers

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND);
    }

    private static String clean(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String titleFrom(String text) {
        String line = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        if (line.isEmpty()) return "New chat";
        return line.length() > 60 ? line.substring(0, 60).trim() + "..." : line;
    }
}
