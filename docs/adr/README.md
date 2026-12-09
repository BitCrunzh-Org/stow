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
| [0002](0002-kotlin-multiplatform.md) | Kotlin Multiplatform as the main language | Proposed |
| [0003](0003-compose-multiplatform-user-app.md) | Compose Multiplatform for the user app on iPhone and Android | Proposed |
| [0004](0004-helper-web-app.md) | Helper web app in Compose for Web (Kotlin/Wasm) | Proposed |
| [0005](0005-backend.md) | Ktor server with PostgreSQL | Proposed |
| [0006](0006-shared-planner.md) | Shared, deterministic planner package; the server decides | Proposed |
| [0007](0007-offline-sync.md) | Own offline sync: action queue up, change feed down | Proposed |
| [0008](0008-reminders.md) | Local reminders; push only as content-free nudges | Proposed |
| [0009](0009-sign-in.md) | Email-link sign-in implemented in Ktor | Proposed |
| [0010](0010-hosting.md) | Docker Compose; trial on Hetzner Cloud, Germany | Proposed |
| [0011](0011-watch-apps.md) | Thin native watch apps, later | Proposed |
| [0012](0012-print.md) | Print pages rendered by the server | Proposed |

Template: [`template.md`](template.md).
