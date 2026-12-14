# Local verification checklist (3C-3B) - nothing below has been run
1. Local Postgres only. Apply 018 (re-run it once more, it must add nothing), then `019_subscription_lifecycle_audit.sql` twice (second run changes nothing). `\d subscription_audit` shows the 4 new columns and `ck_subaudit_action` with PLAN_CHANGED; no `subscription_audit_action_check`.
2. `mvn test -Dtest=SubscriptionLifecycleTest,SubscriptionServiceTest,RedemptionCodeServiceTest,SubscriptionTermTest`, then the full suite.
3. Admin ACTIVATE for a FREE user: one ACTIVE CUSTOM term (source ADMIN, price NULL), `users` expiry = term end, one audit row with `term_id`.
4. Approve a request and redeem a code for users with and without active Pro: no second ACTIVE term; active Pro -> same term, end moved; audit rows REQUEST_APPROVED / CODE_REDEEMED with `term_id`.
5. Redeem the same code from two sessions at once: exactly one succeeds, one term change, code REDEEMED once.
6. Two concurrent ACTIVATE for one user: both succeed serially, exactly one ACTIVE term remains (`select user_id,count(*) from subscription_term where status='ACTIVE' group by 1 having count(*)>1` is empty), the other is CANCELED/EXPIRED.
7. Force a failure after the term insert (e.g. temporary `ALTER TABLE subscription_audit ADD CONSTRAINT x CHECK (false) NOT VALID`, then drop it): user row, terms and audit unchanged.
8. DEACTIVATE: term CANCELED, user FREE. An ADMIN-role user without a grant stays FREE; granting/removing Pro never changes `users.role`.
9. `changePlan` has no endpoint: exercise it from a throw-away test or jshell; old term CANCELED with original end, new ANNUAL term with price 1490.00 EGP.
