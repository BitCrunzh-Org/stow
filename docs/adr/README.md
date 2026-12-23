# Architecture decision records

Each file records one decision: the context, what was decided, the
alternatives and the consequences. Records are never rewritten after they are
accepted. A changed decision gets a new record that supersedes the old one,
and the old one's status says so.

Statuses: **Proposed** (waiting for the owner), **Accepted**, **Rejected**,
**Superseded by ADR-NNNN**. Only the owner (bitcrunzh) accepts or rejects a
record; PRs that add or change records are labelled `spec-change`.

| ADR | Decision | Status |
| --- | --- | --- |
| [0001](0001-record-architecture-decisions.md) | Keep architecture in `docs/architecture.md` and decisions as ADRs | Accepted |
| [0002](0002-kotlin-multiplatform.md) | Kotlin Multiplatform as the main language | Accepted |
| [0003](0003-compose-multiplatform-user-app.md) | Compose Multiplatform for the user app on iPhone and Android | Accepted |
| [0004](0004-helper-web-app.md) | Helper web app in Compose for Web (Kotlin/Wasm) | Accepted |
| [0005](0005-backend.md) | Ktor server with MariaDB | Accepted |
| [0006](0006-shared-planner.md) | Shared, deterministic planner module; the server decides | Accepted |
| [0007](0007-offline-sync.md) | Own offline sync: action queue up, change feed down | Accepted |
| [0008](0008-reminders.md) | Local reminders; push only as content-free nudges | Accepted |
| [0009](0009-sign-in.md) | Email-link sign-in implemented in Ktor | Accepted |
| [0010](0010-hosting.md) | Docker container on the owner's NAS | Accepted |
| [0011](0011-watch-apps.md) | Thin native watch apps, later | Accepted |
| [0012](0012-print.md) | Print pages rendered by the server | Accepted |
| [0013](0013-android-in-trial.md) | Android app in the first trial | Accepted |
| [0014](0014-test-targets-and-android-switch.md) | Test-only JVM targets and an Android build switch | Accepted |
| [0015](0015-background-sync-before-push.md) | Periodic background sync in the trial; push nudges later | Proposed |
| [0016](0016-mulberry-pictograms.md) | Mulberry Symbols as the task pictograms | Accepted |
| [0017](0017-iphone-postponed.md) | iPhone app postponed from the first trial | Proposed |

Template: [`template.md`](template.md).
