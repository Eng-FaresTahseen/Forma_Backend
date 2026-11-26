package com.ft.forma.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ft.forma.config.JsonSupport;
import com.ft.forma.entity.common.IdempotencyRecord;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.common.IdempotencyRecordRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Makes replayed requests safe. The app queues changes while offline and may
 * send the same one twice (for example when the answer was lost). A repeated
 * Idempotency-Key returns the ORIGINAL response and does the work only once.
 *
 * The record is saved in the SAME transaction as the work, so both commit or
 * neither does.
 */
@Service
public class IdempotencyService {

    private static final Duration KEEP = Duration.ofDays(30);

    private final IdempotencyRecordRepository repository;
    private final ObjectMapper mapper = JsonSupport.MAPPER;

    public IdempotencyService(IdempotencyRecordRepository repository) {
        this.repository = repository;
    }

    /**
     * @param type   the response type to store and replay (use Void.class for 204)
     * @param action the real work; returns the response (or null for 204)
     */
    @Transactional
    public <T> T once(User user, String key, String endpoint, Class<T> type, Supplier<T> action) {
        if (key == null || key.isBlank()) {
            return action.get();
        }
        if (key.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key is too long.");
        }

        Optional<IdempotencyRecord> existing =
                repository.findByUser_IdAndIdemKey(user.getId(), key);
        if (existing.isPresent()) {
            IdempotencyRecord r = existing.get();
            if (!r.getEndpoint().equals(endpoint)) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "This Idempotency-Key was already used for a different request."
                );
            }
            return decode(r.getResponseBody(), type);
        }

        T result = action.get();

        try {
            repository.saveAndFlush(
                    new IdempotencyRecord(user, key, endpoint, encode(result))
            );
        } catch (DataIntegrityViolationException e) {
            // Two identical requests ran at the same moment. This one is rolled back;
            // 503 tells the app to retry, and the retry gets the stored answer.
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "The same request is already being processed. Please try again."
            );
        }
        return result;
    }

    private String encode(Object result) {
        if (result == null) return "";
        try {
            return mapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot store response", e);
        }
    }

    private <T> T decode(String body, Class<T> type) {
        if (body == null || body.isEmpty() || type == Void.class) return null;
        try {
            return mapper.readValue(body, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot read stored response", e);
        }
    }

    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    public void purgeOld() {
        repository.deleteOlderThan(Instant.now().minus(KEEP));
    }
}
