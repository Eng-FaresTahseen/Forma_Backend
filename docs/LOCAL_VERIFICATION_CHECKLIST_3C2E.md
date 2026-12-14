# Local verification checklist (3C-2E) - nothing below has been run
1. Apply migrations 014-017 to a LOCAL Postgres; `mvn -q test` (expect: compile fixes, if any, are mechanical).
2. Run the three new test classes first: `QuotaEnforcingAiGatewayTest`, `AiQuotaUsageServiceTest`, `AiQuotaErrorMappingTest`; then `CoachServiceTest`, `FoodAnalysisServiceTest`, `AiRouterTest`, `ScheduledAiGatewayTest`, `AiQuotaSettlementTest`.
3. Start the app: confirm exactly one `@Primary AiGateway` (`quotaEnforcingAiGateway`) and no ambiguity for `scheduledAiGateway` / `aiRouter`.
4. Coach chat with fake/real provider: `ai_quota_reservation` row goes RESERVED -> SETTLED (`operation_id` = `ai_usage_event.operation_id`), `ai_usage_ledger.pending_*` back to 0.
5. Set a tiny `monthly_total_tokens` for a test plan: next chat returns 429 `AI_QUOTA_EXHAUSTED`, no new `ai_usage_event` row. Disable a feature: 403 `AI_FEATURE_DISABLED`.
6. Force a provider failure (bad key): reservation SETTLED with `FAILED_BILLABLE` or RELEASED (no attempts); pending 0.
7. Kill the app mid-call: reservation expires and the reaper releases it.
8. `GET /api/coach/usage`: old fields + `monthly`; compare `totalTokens` with `ai_usage_ledger`.
9. Two parallel chats near the limit: only one reserves (two-session race, see 3C-2C checklist).
