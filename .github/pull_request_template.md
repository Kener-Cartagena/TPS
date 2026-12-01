## Summary

<!-- What does this PR change, and why? -->

## Phase / scope

<!-- e.g. Phase 0 — Project foundation. Link related issues: Closes #123 -->

## Changes

-

## How to test

<!-- Commands or steps a reviewer can follow to verify the change. -->

```bash
cd backend && ./mvnw verify
```

## Checklist

- [ ] The base branch is `develop` (only the release pull request `develop → main` targets `main`; checked by *Branch policy*)
- [ ] CI is green
- [ ] Tests added or updated for new behavior
- [ ] Database changes are in a new Flyway migration (existing migrations untouched; checked by *Migration guard*)
- [ ] No secrets, credentials or `.env` files committed
- [ ] Documentation updated (README / ADR) if behavior or architecture changed
