# Local verification 3C-3C (nothing was compiled or run when this was written)

1. `mvn -q test -Dtest=SubscriptionExpirationTest,SubscriptionLifecycleTest,SubscriptionServiceTest,SubscriptionTermTest`
2. Apply `db/migrations/020_subscription_expiration.sql` twice (must be idempotent). `\d subscription_audit` shows `ck_subaudit_action` with EXPIRED.
3. Give a test user Pro (admin ACTIVATE, expiresAt = 2 minutes ahead). After it passes and the sweep runs (<= 75 s with defaults): `subscription_term.status = 'EXPIRED'`, `users.subscription_plan IS NULL`, one `subscription_audit` row with `action = 'EXPIRED'`. Wait another minute: no new rows.
4. Admin ACTIVATE the same user again: a new ACTIVE term, the old EXPIRED row still present.
5. Start two app instances (or call the job twice at once): still one EXPIRED audit row per expiry.
6. EXTEND twice with the same `expectedExpiresAt`: second call is 409.
