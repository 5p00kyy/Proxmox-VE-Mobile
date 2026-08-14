# Beta Smoke QA

This document records manual validation evidence for the historical `v0.1.0-beta.*` track and the next PVE 8 candidate gate. Do not record private hostnames, public IPs, usernames, tokens, screenshots with sensitive data, or other environment details that should not be public.

## Public-Safe Evidence Template

Use this shape for every manual QA pass:

```text
Date:
Build SHA:
APK type: debug | signed release
Android device/API class:
Proxmox VE major version:
Auth method: password | API token
TLS mode: platform trusted | fingerprint pin | debug insecure lab mode
Result: Pending | Pass | Fail | Blocked
Sanitized notes:
```

Do not include hostnames, IP addresses, usernames, tokens, cookies, tickets, certificate fingerprints from private servers, task IDs from private environments, backup comments, local machine paths, or screenshots with private details.

## First Beta Release Readiness

This table is the readiness source used by `scripts/beta-qa-status.sh` and the final `REQUIRE_BETA_QA_COMPLETE=true` gate. It tracks the minimum evidence for a worthwhile first public beta, not the full post-beta validation matrix.

| Gate | Status | Evidence | Release decision |
| --- | --- | --- | --- |
| Automated beta gate | Pass | `test`, `lint`, debug/release assembly, debug instrumentation compile, connected debug instrumentation tests on a deterministic API 34 emulator, `qaRelease` instrumentation compile, public hygiene, and version/tag checks pass locally and in Android CI. | Required before tag |
| Emulator install and launch | Pass | Pixel-class Android emulator installed and launched the app from Android Studio/debug builds. | Required before tag |
| Real password login and dashboard smoke | Pass | User-supplied Proxmox VE environment reached dashboard; private connection details intentionally not recorded. | Required before tag |
| Core read-only route smoke | Pass | Dashboard, node detail, VM/LXC lists and details, task detail, storage/content, network, users, backups, cluster, and settings rendered through live smoke, fake-backed instrumentation, or both. | Required before tag |
| Release-like TLS UI guardrails | Pass | `qaRelease` login instrumentation verifies insecure TLS controls are not exposed when insecure TLS is unavailable. | Required before tag |
| Self-signed TLS trust-on-first-use smoke | Pass | Pixel-class emulator with dummy credentials verified HTTPS connection, untrusted-certificate prompt, explicit certificate trust, pinned retry, and normal authentication failure without disabling SSL verification. Private connection details intentionally not recorded. | Required for `v0.1.0-beta.2` |
| Known limitations documented | Pass | README, changelog, and release plan identify read-only scope, incomplete mutation areas, no guest console, and no full desktop Web UI parity claim. | Required before tag |
| Public-safe release notes | Pass | `CHANGELOG.md` contains a dated `v0.1.0-beta.1` section with scoped beta claims and known limitations. | Required before publishing release |
| Signed APK workflow result | External | Tag workflow must produce and attach a signed APK after the pre-tag readiness gate passes. | Required before publishing release; not counted by QA status script |

The remaining tables below are validation backlog for improving confidence and planning the next development cycle. Pending rows below this section should not block `v0.1.0-beta.1` unless a failure exposes a concrete beta-breaking defect.

## v0.2.0-beta.1 PVE 8 Release Readiness

This is the selectable release-readiness section for the next continuation beta. It is intentionally all pending until a disposable PVE 8 lab records public-safe evidence. It does not claim that any row has passed, and PVE 9 is outside this gate.

Use this section explicitly for candidate gating:

```bash
BETA_QA_STATUS_SECTION="v0.2.0-beta.1 PVE 8 Release Readiness" \
  REQUIRE_COMPLETE=true ./scripts/beta-qa-status.sh
```

| Gate | Status | Public-safe PVE 8 evidence required | Release decision |
| --- | --- | --- | --- |
| Disposable lab and signed candidate APK | Pending | PVE 8 version, cluster topology class, APK type, Android API class, sanitized setup and cleanup confirmation | Required before candidate promotion |
| Password and invalid-password authentication | Pending | Successful dashboard entry, rejected invalid credentials, no retained failed session | Required before candidate promotion |
| API-token permissions and invalid token | Pending | Authenticated `/access/permissions` probe, restricted-token behavior, rejected invalid token without credential disclosure | Required before candidate promotion |
| TFA challenge and OTP failure | Pending | TFA prompt, rejected invalid OTP, successful valid OTP, no secret values recorded | Required before candidate promotion |
| TLS and release trust policy | Pending | Trusted HTTPS, valid self-signed pin, invalid pin rejection, signed APK trust-all guardrail | Required before candidate promotion |
| Session expiry and HTTP 401 | Pending | Session returns to login, no stale node/task state, no request replay | Required before candidate promotion |
| VM lifecycle and deletion guards | Pending | Start, shutdown, stop, reboot, stopped delete, running delete guard, one task per submission | Required before candidate promotion |
| LXC lifecycle and deletion guards | Pending | Start, shutdown, stop, reboot, stopped delete, running delete guard, one task per submission | Required before candidate promotion |
| VM snapshot operations | Pending | Create, rollback, delete, target identity review, terminal task and final state | Required before candidate promotion |
| LXC snapshot operations | Pending | Create, rollback, delete, target identity review, terminal task and final state | Required before candidate promotion |
| VM and LXC selected configuration edits | Pending | Current values, reviewed update, refreshed final value, denied-permission behavior | Required before candidate promotion |
| VM and LXC migration | Pending | Source and target identity, online/offline behavior if exposed, terminal task and final placement | Required before candidate promotion |
| VM and LXC creation | Pending | Real storage/template/bridge choices, review, collision and offline-node guards, cleanup | Required before candidate promotion |
| Backup creation and deletion | Pending | QEMU and LXC backup tasks, archive visibility, protected-archive guard, cleanup | Required before candidate promotion |
| QEMU and LXC guarded restore | Pending | Unused target VMID, storage validation, collision guard, terminal task, restored guest inspection and cleanup | Required before candidate promotion |
| Task follow-up and failure presentation | Pending | Returned UPID opens task detail and log, terminal success and failure states are accurate | Required before candidate promotion |
| Transport interruption during mutation | Pending | Server-side task count proves no duplicate destructive submission; UI reports a safe uncertain outcome | Required before candidate promotion |
| Logout or server switch during task polling | Pending | Old task and node state do not appear in the replacement session | Required before candidate promotion |

## 2026-06-06 Android Studio Emulator Pass

Environment:

- Android Studio project opened from the repository.
- Pixel 8 API 36 emulator.
- Debug APK built from `revival-2026-baseline`.
- Real user-supplied Proxmox VE environment. Private connection details intentionally not recorded.

Automated gate before/after this pass:

```bash
./gradlew test lint assembleDebug
```

Result: passed.

Observed pass:

- App installs on the emulator.
- App launches from the emulator.
- Login reaches the dashboard against a real Proxmox VE environment.
- Dashboard renders on a Pixel-sized viewport without obvious first-screen layout breakage.
- System status card renders CPU, memory, and uptime values.
- Task activity card renders running/recent/latest task data.
- Node list renders at least one online node.
- Quick action cards render for VM/LXC/storage/network entry points.
- VM list opens from the dashboard and renders stopped/running guests from a real Proxmox VE node.
- VM lifecycle labels render as readable single-line labels on a Pixel-sized viewport.
- VM delete is available for stopped guests and disabled with explicit copy for running guests.
- LXC list opens from the dashboard and renders running containers from a real Proxmox VE node.
- LXC lifecycle labels render as readable single-line labels on a Pixel-sized viewport.
- LXC delete is disabled with explicit copy for running containers.
- LXC task history opens with node and VMID filters populated.
- Task statistics count Proxmox `OK` task results as finished.
- Task detail opens from task history and loads task metadata plus task log output.
- Storage initially exposed a live Proxmox payload compatibility issue where storage `content` arrived as a comma-separated string rather than an array.
- Rebuilt app parses string/array storage content shapes plus numeric storage flags.
- Storage list opens from the dashboard and renders real storage rows on a Pixel-sized viewport.
- Storage card capacity fields remain readable when storage content lists are long.
- Storage content browser opens read-only content for a selected storage.
- Network initially exposed a live Proxmox payload compatibility issue where network boolean fields arrived as numeric flags.
- Rebuilt app parses numeric/string/boolean network flags and renders the network interface list.
- User list opens from the dashboard and renders read-only user rows with disabled planned mutation actions.
- Dashboard quick actions now expose Backups and Cluster routes for beta smoke coverage.
- Backup list opens from the dashboard and renders read-only backup rows plus storage filtering.
- Backup disabled action labels remain readable on a Pixel-sized viewport.
- Cluster screen opens from the dashboard and renders standalone-node cluster status.
- Settings opens and shows the beta version plus disabled planned settings without implying runtime behavior.

## 2026-06-06 Rotation/Resume Source Audit

Source-level fixes:

- App-level session state now uses the AndroidX ViewModel store instead of Compose-only `remember`, reducing rotation risk for the authenticated session, current server, and cached nodes.
- Saved credential restore is initialized in an ordered Activity effect and skips rewriting the current server when the app session is already active.
- Login form drafts use saveable state for non-secret fields so host, port, username, realm, TLS, fingerprint, save-credentials, and API-token ID survive rotation before submission. Passwords and API token secrets remain in in-memory state instead of Android saved-instance-state bundles.
- Saved login prefill runs once per login composition, keeps restored non-secret drafts from being overwritten, and reloads memory-only saved password/API-token secret values from encrypted storage only when the restored non-secret draft still matches the saved credential entry.
- Task filter drafts for status, type, and VMID use saveable state so in-progress filter edits survive rotation before applying.

Emulator smoke evidence:

- Rebuilt debug APK installed over existing app data without clearing saved credentials.
- Saved login form remained populated after an Activity relaunch triggered by an attempted rotation.
- Saved login reached the dashboard after the Activity/ViewModel recreation fix.
- Latest rebuilt debug APK also reached the dashboard from encrypted saved credentials after reinstall with app data preserved.
- Dashboard remained visible and usable after Home/background plus launcher resume.
- Post-resume logcat scan found no fatal app crash entries.
- Forced landscape could not be counted as verified because the emulator returned to portrait after relaunch.
- Login screen was manually forced into landscape during a later emulator pass; the form remained scrollable and the submit button was reachable. This is partial login-screen coverage only, not a full route-matrix landscape pass.

## 2026-06-07 Focused Emulator And Instrumentation Pass

Environment:

- Pixel 8 API 36 emulator.
- Debug APK built from `revival-2026-baseline`.
- Private user-supplied Proxmox VE environment used only for already-authenticated route resume smoke.
- No private screenshots, hostnames, guest names, task IDs, fingerprints, or endpoint details recorded.

Automated checks:

```bash
./gradlew compileDebugAndroidTestKotlin connectedDebugAndroidTest
scripts/qa-release-tls-smoke.sh
```

Result: debug instrumentation passed with 59 executed tests plus one skipped `qaRelease`-only smoke after forced-safe TLS UI and constrained viewport coverage were added. Release-like `qaRelease` login TLS smoke passed as a focused one-test instrumentation run.

Observed pass:

- Login screen instrumentation renders the real `MainActivity` without saved credentials.
- Local API-token mode can be enabled from the login UI without contacting a Proxmox host.
- An invalid SHA-256 fingerprint shows validation copy and keeps the connect action disabled.
- A well-formed SHA-256 fingerprint allows the local form to become submittable when required API-token fields are present.
- Activity recreation preserves non-secret API-token login draft state and certificate fingerprint text.
- Forced-safe login TLS instrumentation verifies HTTPS defaults on, certificate fingerprint input remains visible, SSL verification remains checked and disabled when insecure TLS is unavailable, the debug-only insecure warning is absent, invalid fingerprints block Connect, and valid fingerprints allow Connect with required credentials.
- Release-like login instrumentation verifies that debug-only insecure TLS controls are not exposed when insecure TLS is unavailable: SSL verification remains checked and disabled, the insecure warning is absent, and fingerprint validation still gates form submission.
- Activity recreation preserves unsaved task-filter type and VMID drafts before filters are applied.
- Fake-authenticated post-login dashboard, node detail, VM list/detail, LXC list/detail, storage, node-scoped network, users, backups, cluster, settings, task list, node-scoped task list, resource-filtered task list, and task-detail routes render loaded fixture content after Activity recreation and Home/background-style resume transitions.
- Fake-backed constrained viewport instrumentation renders compact portrait dashboard content and compact landscape VM/task detail route identity content without live Proxmox data.
- Activity recreation reloads synthetic task-detail status and log content from a fake repository after restoring the encoded task route.
- Fake authenticated instrumentation can render Settings, server list, dashboard, tasks, node-scoped tasks, resource-filtered tasks, task detail, network, node-scoped network, storage, users, backups, and cluster route entry points without live Proxmox data.
- Fake-backed instrumentation can render populated node, VM, LXC, task detail, storage, node-scoped network, users, backups, cluster, and dashboard routes through the real navigation host without live Proxmox data.
- Fake task-detail instrumentation can render a synthetic task summary and log lines from a fake repository through the real task-detail route without live Proxmox data.
- Fake storage instrumentation can render a synthetic storage card, browse synthetic storage content, and show read-only content rows without live Proxmox data.
- Fake network instrumentation can render synthetic bridge and Ethernet interfaces for a node-scoped route without live Proxmox data.
- Fake users instrumentation can render synthetic enabled and disabled user rows without live Proxmox data.
- Fake backups instrumentation can render synthetic backup storage and read-only backup rows without live Proxmox data.
- Fake cluster instrumentation can render synthetic cluster quorum and node status rows without live Proxmox data.
- Fake dashboard instrumentation can render synthetic node and task summary data without live Proxmox data.
- Fake VM/LXC instrumentation can submit a synthetic lifecycle start action, receive a synthetic Proxmox-style UPID, show the persistent task handoff card, and navigate through the real View Task UI to the task-detail route without live Proxmox data.
- Fake VM/LXC instrumentation can recreate the Activity after a synthetic lifecycle task is returned, keep the persistent task handoff card through the retained ViewModel, and still navigate to the task-detail route without live Proxmox data.
- Fake VM/LXC instrumentation can render running-resource delete guards as visible disabled actions without live Proxmox data.
- Fake VM/LXC instrumentation can render failed start actions as inline errors without showing a task handoff CTA.
- LXC detail route resumed from Home/launcher on the emulator with top app bar, loaded data, scroll position, read-only snapshot copy, and read-only resource copy still visible.
- Focused post-resume logcat scan found no fatal app crash entries.

Not counted as complete:

- Manual forced landscape route evidence was not counted because the emulator returned to the launcher during the attempt; fake-backed constrained landscape instrumentation now covers representative VM and task detail routes only.
- The instrumentation pass does not prove live API-token authentication, live TLS/fingerprint connection success, live task-log loading, process-death session restore, or disposable lifecycle task handoff.
- The release-like TLS smoke uses a debuggable, debug-signed release-like APK; it does not prove final signed release artifact install behavior.
- The lifecycle task-handoff recreation smoke proves config-change retention only; it does not prove process-death persistence.

Still requires emulator/manual smoke:

- Rotate while logged in on dashboard and verify the app stays authenticated, the dashboard remains on screen, and refresh still works.
- Rotate on VM, LXC, storage, network, users, backups, tasks, task detail, cluster, and settings screens and verify the route, top app bar padding, scrollability, and loaded data remain usable.
- Rotate while typing unsaved login/task-filter drafts is covered by instrumentation; keep manual spot checks for visual clipping and keyboard behavior.
- Background and resume from dashboard, task detail, VM list, and LXC list and verify polling resumes without duplicated snackbar/task notices.
- Test one narrow/small-phone viewport and landscape mode for clipped top bars, wrapped action labels, and inaccessible bottom content.

Still pending:

| Blocker | Status | Public-safe evidence required |
| --- | --- | --- |
| API token login smoke | Pending | Auth method, Proxmox major version, APK type, pass/fail notes without token ID or username |
| TLS fingerprint/self-signed smoke | Pending | TLS mode, certificate flow outcome, pass/fail notes without private fingerprint values |
| Invalid credential error-state smoke | Pending | Auth mode and user-visible error behavior without attempted username or host |
| Invalid TLS error-state smoke | Pending | TLS mode and user-visible error behavior without endpoint details |
| VM lifecycle smoke on disposable guest | Pending | Action names, task handoff result, and guest type/name sanitized |
| LXC lifecycle smoke on disposable guest | Pending | Action names, task handoff result, and container type/name sanitized |
| Task detail/log handoff smoke after lifecycle actions | Pending | Whether returned task notice opens task detail/log without private UPID/log content |
| Route matrix rotation and background-resume smoke | Pending | Route name, orientation/resume result, and any clipping/crash notes without screenshots unless sanitized |
| Small-phone and landscape viewport smoke | Pending | Device/API class and route names with clipping/accessibility notes |

## Beta Evidence Capture Matrix

Record each pass with sanitized route names and outcomes only. Do not record real node names, guest names, VMIDs, UPIDs, usernames, hosts, IP addresses, fingerprints, tokens, or screenshots from private environments.

### Auth And TLS Smoke

| Scenario | Required evidence | Result |
| --- | --- | --- |
| Password login succeeds | APK type, Android device/API class, Proxmox VE major version, TLS mode, dashboard reached | Pending |
| Password login fails with invalid credentials | APK type, auth method, visible error behavior, no active session remains | Pending |
| API token login succeeds | APK type, Android device/API class, Proxmox VE major version, TLS mode, dashboard reached | Pending |
| API token login fails with invalid token | APK type, visible error behavior, no active session remains | Pending |
| Platform-trusted HTTPS succeeds | TLS mode, Proxmox VE major version, dashboard reached | Pending |
| Fingerprint-pinned self-signed HTTPS succeeds | TLS mode as fingerprint pin, visible certificate flow outcome, dashboard reached | Pending |
| Invalid fingerprint or invalid TLS fails clearly | TLS mode, visible error behavior, no active session remains | Pending |
| Release build blocks insecure trust-all mode | APK type as signed release or release candidate, visible behavior, no insecure connection path | Pending |

### Disposable Lifecycle Smoke

Run only against disposable lab guests. Capture action outcomes without guest names, IDs, task IDs, or task log content.

| Resource | Action | Required evidence | Result |
| --- | --- | --- | --- |
| VM | Start | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| VM | Graceful shutdown | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| VM | Force stop | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| VM | Reboot | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| VM | Delete stopped guest | Confirmation shown, delete submitted once, returned task notice appears, task detail/log route opens | Pending |
| VM | Delete running guest | Delete blocked with clear copy, no task notice is carried over | Pending |
| LXC | Start | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| LXC | Graceful shutdown | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| LXC | Force stop | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| LXC | Reboot | Confirmation shown, action submitted once, returned task notice appears, task detail/log route opens | Pending |
| LXC | Delete stopped container | Confirmation shown, delete submitted once, returned task notice appears, task detail/log route opens | Pending |
| LXC | Delete running container | Delete blocked with clear copy, no task notice is carried over | Pending |

### Route Rotation And Resume Smoke

For every route, verify portrait, forced landscape where possible, Home/background plus launcher resume, back navigation, top app bar padding, scrollability, and loaded-data usability. Logcat should be scanned for fatal app crash entries after resume. Evidence should state `Pass`, `Fail`, or `Blocked` per route.

| Route | Rotation evidence | Resume evidence | Notes |
| --- | --- | --- | --- |
| Login | Pending | Pending | Include unsaved non-secret draft preservation |
| Dashboard | Pending | Pending | Include manual refresh after resume |
| Node detail | Pending | Pending | Include node context preservation |
| VM list | Pending | Pending | Include action labels and task notice behavior |
| VM detail | Pending | Pending | Include read-only config/snapshot areas |
| LXC list | Pending | Pending | Include action labels and task notice behavior |
| LXC detail | Pending | Pass | Portrait route resumed from Home/launcher with read-only snapshot/resource areas visible; no fatal crash entries after resume |
| Storage list | Pending | Pending | Include long content labels and capacity fields |
| Storage content browser | Pending | Pending | Include read-only content browsing |
| Network list | Pending | Pending | Include global and node-scoped entry paths |
| Users | Pending | Pending | Include disabled mutation actions |
| Backups | Pending | Pending | Include storage filtering and partial failure state if available |
| Tasks | Pending | Pending | Include global, node-scoped, and resource-filtered paths |
| Task detail/log | Pending | Pending | Include returned lifecycle task handoff after disposable smoke |
| Cluster | Pending | Pending | Include standalone or clustered response shape |
| Settings | Pending | Pending | Include beta version and disabled settings |

## Automation Candidates

The current beta blocker evidence is still mostly manual, but checked-in instrumentation smoke now covers local login rendering, API-token mode controls, fingerprint validation, Activity recreation for non-secret login and task-filter draft state, fake authenticated post-login route lifecycle coverage for dashboard, node detail, VM list/detail, LXC list/detail, storage, node-scoped network, users, backups, cluster, settings, task list, node-scoped task list, resource-filtered task list, and task detail, fake authenticated route-host entry points, fake-backed node/VM/LXC/task detail/storage/network/users/backups/cluster/dashboard route rendering through shared public-safe fixtures, fake-backed storage-content empty state, network empty state, users empty state, backups empty state, cluster error state, dashboard task-summary error state, fake VM/LXC returned-task handoff to task-detail routes, fake lifecycle task-handoff card persistence across Activity recreation, and fake VM/LXC guarded-action UI states. The narrowest next automatable steps are:

- Expand fake-backed route tests for partial-data and guarded-action states where those states materially affect beta confidence.
- Add release-flavor login/TLS guardrail smoke that proves the public beta APK does not expose debug-only insecure TLS behavior.
- Add more fake-API Compose variants for partial lifecycle/task-notice states where they materially affect beta confidence.
- Keep API-token, TLS/fingerprint, and disposable lifecycle passes as manual or lab-backed tests until a disposable Proxmox fixture exists.

Media readiness:

- Private emulator screenshots from this pass must not be used as release media.
- Public release screenshots remain pending until they can be captured from a disposable lab or fully sanitized sample environment.
- Release media must avoid hostnames, IP addresses, usernames, backup notes, task log identifiers, tokens, tickets, cookies, certificate fingerprints tied to a private server, and local machine paths.

## Public Release Media Manifest

Use this manifest before adding screenshots or recordings to the README or GitHub Release notes. Leave entries as `Pending` until the file is captured from a disposable lab or fully sanitized sample environment.

| File | Screen or workflow | Source type | Sanitized identifiers | Caption or alt text | QA status |
| --- | --- | --- | --- | --- | --- |
| `login-tls.png` | Login with TLS/fingerprint controls | Disposable lab or fully sanitized capture | Pending | Pending | Pending |
| `dashboard.png` | Dashboard summary and node/task overview | Disposable lab or fully sanitized capture | Pending | Pending | Pending |
| `vm-detail.png` | VM list/detail with lifecycle and read-only data | Disposable lab or fully sanitized capture | Pending | Pending | Pending |
| `lxc-detail.png` | LXC list/detail with lifecycle and read-only data | Disposable lab or fully sanitized capture | Pending | Pending | Pending |
| `task-detail.png` | Returned task follow-up and task log view | Disposable lab or fully sanitized capture | Pending | Pending | Pending |
| `read-only-admin.png` | Storage, backup, cluster, network, or users read-only slice | Disposable lab or fully sanitized capture | Pending | Pending | Pending |
