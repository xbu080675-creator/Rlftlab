# RiftLab Agent — major reconstruction

Product direction: **a Kiko-class Agent app with an embedded esports data engine**, not an AI tab inside the old companion.

- Base: dsh-Go-Kiko commit `5f8d072ea3cc605270a377f5a484d5458d995bd1`. Reuse the actual Flutter shell, drawer, composer, themes, sessions, model configuration, Harness and MCP transport, rather than recreating their appearance in Compose.
- Native engine: preserve the existing Kotlin providers, match identity gates, schedule, roster, historical archives, BP, timeline, local inference and source attribution. Initialize from application context, not a foreground activity.
- First integration: four read-only MCP tools with strict arguments, stable IDs, explicit unavailable states and bounded pagination. Historical match evidence currently requires that the exact detail is already loaded; autonomous historical retrieval is a later milestone. Timelines are limited to completed games.
- No change to the existing RiftClaw Weibo-only protocol. The esports tools neither request accessibility nor operate the game.
- Development application ID `com.riftlab.app.agent` is intentionally separate. Before replacing the current installation, verify signing certificate, package identity, data migration, OTA and hardcoded Kiko identifiers. Do not reuse Kiko's update channel or release credentials.

## Materialize the first integration workspace

```sh
python3 agent-host/prepare.py ../riftlab-agent-host
```

This checks out the exact Kiko revision and creates a native Android library from RiftLab's sources, then wires the catalog and execution path into Kiko's existing MCP bridge. The legacy Compose launcher is not merged. The generated workspace is a first integration scaffold, not a verified release. It needs a build with the pinned Flutter/Android toolchain, dependency and manifest reconciliation, native bridge tests, package/branding/OTA audit and device testing.

## Migration milestones / acceptance gates

1. Build the Flutter host plus native engine; verify read-only tools/list and tools/call with real evidence and missing-data cases.
2. Move esports tools to an independent always-available, permission-scoped MCP provider (not tied to phone-control enablement); add autonomous match detail, team, roster and patch retrieval.
3. New Flutter esports workspace using the actual Kiko design system; schedule, match detail, draft, timeline, scouting, report and video interfaces. Retain legacy data and capabilities, not legacy navigation.
4. Add professional Skills, evidence references, agent team workflows, report persistence, cancellation and background execution. Use data provenance and explicitly distinguish facts from hypotheses.
5. Replace all Kiko-specific branding, package references, release feed, privacy disclosures and any assets not permitted for reuse; preserve upstream license notices. Verify accessibility and background execution do not steal foreground.
6. Sign and migrate to the original app identity only after compatibility checks. No automatic publication during reconstruction.
