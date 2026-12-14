# Local verification checklist - 3B-2
1. Never use the live Supabase DB. Unit tests only (mocks, no Spring context, no network):
   `mvn test -Dtest='AiCostCalculatorTest,CostPersistenceTest,UsageParsingTest,AttemptTrackingTest,JpaAiUsageRecorderTest,AiTokenUsageServiceTest,AiRouterTest,ProviderAdaptersTest,VisionAdaptersTest,CoachServiceTest,FoodAnalysisServiceTest,ScheduledAiGatewayTest'`
2. On a COPY/local Postgres: apply `db/migrations/010` then `011` (or start with ddl-auto=update). Check `select provider, model, version, input_per_1m, output_per_1m from ai_model_price;` shows 2 seeded rows.
3. Hand-check one calculation against the formula in `docs/AI_COST_ACCOUNTING_3B2.md`.
4. Run the native aggregates (`costByDay/Month`) once on the local DB: they use Postgres `to_char`, and Hibernate JPQL sums over `cost_usd` were never executed.
5. Confirm a Groq attempt shows `cost_status='UNKNOWN'`, never `0`.
6. Re-verify prices on the official pages (links in the cost doc) before relying on them.
