# Local verification checklist - 3B-1
1. Never run against live Supabase. Use a local/disposable Postgres or no DB.
2. Unit tests only (no Spring context, no network):
   `mvn test -Dtest='UsageParsingTest,AttemptTrackingTest,JpaAiUsageRecorderTest,AiTokenUsageServiceTest,AiRouterTest,ProviderAdaptersTest,VisionAdaptersTest,CoachServiceTest,FoodAnalysisServiceTest,ScheduledAiGatewayTest,RoutingAndCapabilityTest,ConversationAndHealthTest,VisionRequestTest'`
3. Apply `db/migrations/010_ai_usage_attempt_tokens.sql` (or let ddl-auto=update add it) on a COPY first.
4. With fake keys/mocked providers: one coach call -> rows share `operation_id`, `attempt_seq` 1..n.
5. `GET /api/coach/usage` -> old fields unchanged + `tokens`.
6. `select usage_accuracy, count(*) from ai_usage_event group by 1;` legacy rows show NULL.
