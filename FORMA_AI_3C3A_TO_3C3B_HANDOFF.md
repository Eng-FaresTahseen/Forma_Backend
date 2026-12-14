# 3C-3A -> 3C-3B handoff
- Migration used **018** (next **019**). `subscription_term` exists; nothing writes it except the backfill.
- 3C-3B should: persist terms from the three existing grant paths (`SubscriptionService.changeSubscription`/`approve`, `grantFromCode`) in the SAME transaction as the user-row + audit write, using `SubscriptionTermService.newTerm` / `newCustomTerm` (end any prior ACTIVE term first: the partial unique index will reject a second one); decide how renewal anchors to the previous end; keep `users.*` as the effective-plan source or switch reads deliberately.
- Open: compile + `mvn test`, run migration 018 locally (checklist), expiry handling for terms (no scheduler yet).
