# Handoff 3A -> 3B (usage metering)

- 3A changed only the prompt context. All AI calls still go through `AiGateway` -> `AiRouter`; usage rows are still written by `JpaAiUsageRecorder`, feature names unchanged (`COACH_CHAT`, etc.).
- The context is bigger than before (profile + schedule + adherence + today's progress). Expect a few hundred more input tokens per Coach call; measure real numbers in 3B instead of estimating. The builder output is one string, so its length is easy to log or count where `AiRequest` is built (`CoachService.ask`, `CoachConversationService.systemPrompt`).
- `CoachContextBuilder` constructor now also takes `PlatformTransactionManager`; tests that mock the builder are unaffected.
- Not in 3A, left for 3B/3C: token metering, cost, budgets, quota/plan changes, Flutter UI.
- Known data gaps (no entity exists): activity level, dietary preferences, meal items, body measurements.
- Open risk: nothing from 3A was compiled or run yet. Run `docs/LOCAL_VERIFICATION_CHECKLIST_3A.md` first.
