# Local verification checklist (3C-3A) - nothing below has been run
1. Local Postgres only. Apply 013-017, then `018_subscription_terms.sql`; run it twice (second run must change nothing).
2. `select count(*) from users where subscription_plan in ('PRO','PREMIUM')` equals `select count(*) from subscription_term`; no user with two ACTIVE terms.
3. For a sample: `subscription_term.current_period_end = users.subscription_expires_at`; `users`, `subscription_audit`, `pro_redemption_code` row counts and values unchanged.
4. `mvn test -Dtest=SubscriptionTermTest` (needs working directory = project root for the migration-file check), then `SubscriptionServiceTest`, `PlanCatalogueTest`.
5. Start the app: Hibernate accepts `subscription_term` (ddl-auto) and the script's constraints are present (`\d subscription_term`).
