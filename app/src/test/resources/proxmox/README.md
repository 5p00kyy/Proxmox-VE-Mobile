# Proxmox API Fixtures

These fixtures are checked-in, public-safe samples for serialization tests. They
are grouped by the targeted Proxmox VE major version and response family:

```text
proxmox/
  pve8/
    read/
    lifecycle/
    mutation/
  pve9/
    read/
    lifecycle/
    mutation/
```

The payloads are hand-authored from the documented JSON API response shapes,
not copied from a live or private server. Node names, task IDs, users, and
fingerprints are synthetic. The version directories identify the schema target
for the test case, not a claim that every field is version-exclusive.

Provenance:

- PVE 8 API viewer: https://pve.proxmox.com/pve-docs-8/api-viewer/index.html
- PVE 9 API viewer: https://pve.proxmox.com/pve-docs-9-beta/api-viewer/index.html
- Current API viewer: https://pve.proxmox.com/pve-docs/api-viewer/index.html
- API schema source: https://github.com/proxmox/pve-docs/blob/master/api-viewer/apidata.js

Phase 1 tests response parsing and separately verifies the declared mutation
form contracts. These fixture tests do not make live network requests. Mutation
samples use the documented raw UPID response shape.

The PVE 8 read fixtures additionally cover VM and LXC inventory, snapshots,
selected configuration fields, effective permissions, terminal task failures,
task logs, and the standard `data` plus `errors` failure envelope. They are
schema fixtures only and do not establish live compatibility or support.

PVE 8 mutation fixtures cover the raw task responses consumed by the existing
LXC, snapshot, migration, backup, restore, and guest-creation paths. Selected
configuration updates intentionally use the documented `data: null` envelope.
