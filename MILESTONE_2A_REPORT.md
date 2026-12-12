# Milestone 2A report: conversations, context, structured answers

Status: **implemented by static code changes. Nothing was built, tested or run at runtime in this phase.**
Claude's sandbox has no Maven/Spring/Jackson jars. The only check done: the new/changed files were compiled with
`javac` against hand-written stub signatures of Spring/JPA/Jackson (no errors reported in them). That proves syntax and
internal types, not that the real library APIs behave as assumed. `mvn test` / `mvn package` / `docker build` must be run by you.

## 1. Delivered
| Requirement | Implementation |
|---|---|
| Persisted conversations/messages | tables `coach_conversation`, `coach_message`; entities `entity/coach/CoachConversation`, `CoachMessage`; repositories `repository/coach/CoachConversationRepository`, `CoachMessageRepository`; `service/CoachConversationStore` (all DB work, short transactions) |
| Ownership | every lookup uses `(id, JWT user id)`; foreign/missing = 404 "Conversation not found." |
| Stateless path preserved | `CoachService` and `POST /api/coach/chat` (no conversationId, TEXT) unchanged in behaviour; `CoachServiceTest` untouched |
| Bounded history + summaries | `CoachConversationService.maybeSummarize` (feature `COACH_SUMMARY`), `Conversation.normalize` with `plan.historyTurns`, summary capped 1500 chars, conditional update `applySummary` so concurrent/duplicate runs cannot double-apply |
| Request-relevant context | `CoachContextBuilder.build(userId, Set<Topic>)`, `Topic{WORKOUT,NUTRITION,PROGRESS}`, `detectTopics` (keywords, EN+AR); unknowns written as "unknown"/"none"; `build(userId)` kept = old behaviour |
| Structured answers | `dto/StructuredDtos` (`WorkoutPlanData`, `NutritionPlanData`...), `dto/CoachData`, `logic/StructuredOutputParser` (validation), `logic/StructuredTextRenderer`, `service/CoachPrompts`; bounded repair (default 1) |
| Idempotency / no duplicate turns | optional `clientMessageId` (unique per conversation) + `reply_to_seq`; row lock on the conversation serialises appends |
| Compatibility | `ChatRequest`/`ChatResponse` gained optional/additive fields; 4-arg `ChatResponse` constructor kept |
| Docs/config | `docs/COACH_API.md`, `application.properties` (`coach.conversation.*`, `coach.context.*`, `coach.structured.*`), `.env.example` (commented names), `db/migrations/002_coach_conversations.sql` |

Edited existing files: `CoachDtos`, `CoachController`, `CoachContextBuilder` (constructor now also takes `NutritionLogRepository`, `WeightLogRepository`),
`CoachService` (5 constants made package-private, nothing else), `RateLimitFilter` (conversation messages share the chat budget),
`application.properties`, `.env.example`. Added tests: `logic/StructuredOutputParserTest`, `service/CoachContextTopicsTest` (small, not run).

## 2. Flow of a saved message (`CoachConversationService.chat`)
1. 400 if `FOOD_ANALYSIS`; plan lookup; 503 if no provider; 404 if conversation not owned.
2. Same `clientMessageId` already answered -> return saved answer, no charge.
3. Reserve quota (429 + refund when over limit).
4. Save the user message (idempotent), build prompt (system + topic context + summary + trimmed history), call `AiRouter`.
5. Structured: parse/validate; if invalid, up to `max-repair-attempts` repair calls; still invalid -> 502 "The coach could not prepare that plan." (quota refunded, user message stays saved).
6. Save the coach message (never two for one user message; a lost race returns the first answer and refunds).
7. After the answer: summarise older turns if over the trigger (failure only logged).

## 3. Decisions
- Schema-constrained generation is **not** used: `AiRequest` has no schema field and vendors differ. Output is parsed and validated server-side instead.
- Stored plan JSON is the re-serialised validated record, never the raw model text. Stored in a `text` column (not jsonb).
- Structured calls use `max(plan max tokens, coach.structured.max-output-tokens=2000)`.
- Repair prompt contains only field-path problems; logs contain only those paths, never model text or user data.
- Delete is a hard delete; archive is a flag. Feature names: `COACH_CHAT`, `COACH_SUMMARY`, `COACH_WORKOUT_PLAN`, `COACH_NUTRITION_PLAN`.
- Stored payloads are read back with Jackson 2 (`JsonSupport`) into the DTO records, so the web layer never serialises a Jackson-2 tree.

## 4. Known limitations
1. Not runtime-verified at all (see top). Hibernate/Spring Data query derivation, `@Lock`, the JPQL update and record (de)serialisation are the first things to watch.
2. Summarisation runs synchronously after the answer (extra latency on the turn that triggers it); the time-budget issue from Milestone 1 still applies.
3. Topic detection is keyword based; unusual phrasing falls back to the default (profile + targets + plan + recent workouts).
4. A failed provider call leaves the user message saved without a coach reply; a later turn merges consecutive user turns.
5. Numeric plan checks are sanity bounds, not nutrition/medical correctness. Plans are advice text, not saved plans.
6. No title rename endpoint, no total counts in list, no automatic retention/purge, 500-message cap per conversation.
7. Rate limiting stays per instance (in memory).
8. Milestone 1 known issues (section 7 of `MILESTONE_1_REPORT.md`) remain.

## 5. Extending for 2B (FOOD_ANALYSIS) without breaking 2A
See `MILESTONE_2A_TO_2B_HANDOFF.md` section 5.
