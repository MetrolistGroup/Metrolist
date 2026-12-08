# Local library synchronization implementation plan

> **For agentic workers:** Use subagent-driven-development for independent storage and transport tasks, then integrate and review.

**Goal:** Manually synchronize personal album collections and ratings between paired Android and Windows clients over the LAN.

**Architecture:** Retain existing UI tables, add persistent synchronization identities and versioned records, and merge those records transactionally. Extend authenticated Device Connect with a separately negotiated library capability and bounded encrypted snapshot exchange. Shared settings present progress and remote acknowledgement.

**Tech Stack:** Kotlin Multiplatform, Room, kotlinx.serialization, existing Device Connect WebSocket/AES-GCM transport and Compose settings.

**Spec:** ../specs/2026-12-05-local-library-sync-design.md (user approved in chat).

## Global constraints

- Keep all dirty prior feature work. No commits, publication, version bump, dependency updates or new servers.
- Finish the current schema72 APK and Windows ZIP before editing synchronization code.
- Preserve existing pairing authorization, account checks and playback semantics.
- Shared English and Spanish resources; prior user-authorized local Spanish exception applies.
- Tests only in existing migration/backup/protocol suites, no coded UI tests.
- Build sequentially with one worker and local Java25/Gradle9.9.2; no concurrent Gradle instances.

## Task 1: Persistent merge records

Files: shared/db/PersonalLibrary.kt, db/daos/PersonalLibraryDao.kt, db/MusicDatabase.kt, db/DatabaseMigrations.kt; new db/PersonalLibrarySync.kt; backup/BackupFormat.kt and LegacyBackupConversion.kt; existing DesktopDatabaseMigrationTest and backup tests. Export schema73.

- [ ] Introduce stable global collection identity and versioned per-name, membership, order and rating records with deletion markers.
- [ ] Wrap existing local mutation entrypoints in transactions that update UI data and synchronization records together. Seed old records consistently without treating old snapshots as newer edits.
- [ ] Expose serializable `PersonalLibrarySyncSnapshot` plus `suspend MusicDatabase.exportPersonalLibrarySync(): PersonalLibrarySyncSnapshot` and `suspend MusicDatabase.mergePersonalLibrarySync(snapshot: PersonalLibrarySyncSnapshot): PersonalLibrarySyncSnapshot`.
- [ ] Merge validated versions by timestamp and stable change ID; deletion markers retained; preserve new edits during exchange. Same-name independent collections remain distinct. Canonical playlist membership IDs remain normalized.
- [ ] Extend existing database and backup tests for migration, idempotence, conflicting edits, deletions, order and preservation across reopen/backup.

## Task 2: Authenticated library exchange

Files: shared/deviceconnect/DeviceConnectProtocol.kt and DeviceConnectManager.kt; new deviceconnect/DeviceConnectLibrarySync.kt; existing DeviceConnectManagerIntegrationTest and codec suite.

- [ ] Add optional authenticated capability, default absent/false for older peers. Add dedicated encrypted chunk/message type independent from playback.
- [ ] Expose database attachment/provider to manager and `suspend syncPersonalLibrary(peerId: String)`. Expose per-peer sync status flow for settings.
- [ ] Request snapshot, merge on receiver and return merged snapshot, merge on initiator and acknowledge. Report success only following remote persistence confirmation. Apply bounded count/bytes/time, request identity checks and cancellation on disconnect/account change.
- [ ] Reject unpaired or incompatible peers; prohibit unrelated unsolicited responses; bound concurrent exchanges. Existing playback outbox and queue state remain untouched.
- [ ] Extend existing protocol/integration tests; exercise malformed payloads, authentication, capability, retries and persistence acknowledgement.

## Task 3: Shared settings and platform wiring

Files: shared/ui/settings/DeviceConnectSettings.kt, AndroidDeviceConnect.kt, DesktopDeviceConnect.kt and settings host factories; shared resource catalogs; Android LegacyInstallMigration.kt; docs/device-connect.md and docs/checks.md.

- [ ] Wire database providers on both hosts and expose compatible connected peers' synchronization action with localized status/error/retry.
- [ ] Reuse existing pairing UI. Do not initiate audio transfer or automatic/background synchronization.
- [ ] Register schema73 identity in Android legacy detection; preserve backup compatibility and documentation.

## Task 4: Integration and verification

- [ ] Review complete interface compatibility and scoped diff. Format changed Kotlin, validate resource catalogs.
- [ ] Run migration/backup and Device Connect protocol suites; record unrelated failures explicitly.
- [ ] Build APK and Windows package sequentially. Test paired clients if available; report unverified real-device behavior.
- [ ] Deliver final artifacts with concise Wi-Fi pairing/synchronization instructions.

## Ledger

Ruling: continue in the existing isolated local fork workspace because all prior user changes live here; no new checkout or staging.

Ruling: stable IDs define collection identity, never display names. This prevents accidental merging of independent same-name collections.

Ruling: existing Device Connect same-account/anonymous identity policy remains authoritative. Library synchronization does not weaken authentication.
