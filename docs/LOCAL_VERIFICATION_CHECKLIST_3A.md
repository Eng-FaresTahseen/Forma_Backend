# Local verification checklist - Milestone 3A

Nothing below was run by the assistant (no Maven/Spring jars in its sandbox).

1. `mvn -q -Dtest=CoachContextBuilderTest,CoachContextTopicsTest,CoachServiceTest,SchedulerFailureMappingTest test`
   (mock-only, no database). Note: `FormaApplicationTests` is a `@SpringBootTest`; skip it unless your `.env`/profile points to a test DB, not Supabase.
2. `mvn -q -DskipTests compile` (the builder constructor gained a `PlatformTransactionManager`).
3. Run the app locally, log in, `POST /api/coach/chat` with "What did I eat yesterday?" -> reply uses your logged totals, says meals are not stored.
4. "How many calories do I have left today?" with and without a nutrition log today -> number vs "no entry yet".
5. "What should I train today?" -> matches today's plan day; "Have I been consistent this week?" -> uses session counts.
6. Change weight / plan / a log in the app, ask again -> the new value appears in the next reply.
7. New user with no profile or logs -> coach says it does not have the data, never "0".
8. Ask for a workout plan and a nutrition plan -> the WORKOUT_PLAN / NUTRITION_PLAN cards still render in Flutter.
