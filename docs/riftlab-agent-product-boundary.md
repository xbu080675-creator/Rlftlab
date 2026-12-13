# RiftLab product boundary

RiftLab is a standalone professional esports Agent, not a general-purpose Agent with an esports plug-in. DSH Go and dsh-Go-Kiko are separate products. Reuse their Flutter visual language and infrastructure, not their product surface or default assistant persona.

## Retain as infrastructure
- Local Harness, configurable model providers, streaming, sessions, background execution, file import/export and report generation.
- MCP, skills and multi-agent orchestration as mechanisms for esports research.
- Evidence tracking, cache, provider diagnostics and esports-specific memory. Device access only when justified by a specific feature, explicitly enabled, and never needed for ordinary esports queries.

## Product surface
- Default esports research chat, dedicated match/league/team/player discovery and match evidence.
- Dedicated BP, game timelines, roster/transfer research and report workflows.
- Live/historical data with clear sources, coverage, time, missing fields and uncertainty; no invented match records.
- Settings for models, data providers, cache, privacy, updates, and relevant analysis preferences.
- Remove consumer companion, social/pairing, tavern/roleplay, general task catalog and unrestricted phone automation from the default product experience. Evaluate removing their native permissions/dependencies after feature audit; hiding a page is not a security boundary.
- Out-of-domain requests should be politely redirected; domain-relevant auxiliary tasks (translation, calculations, document creation, source retrieval) remain supported.

## Release gates
1. Independently identifiable package, name, launcher and product copy; separate signing and OTA; no upstream release feed.
2. Cold-start team BO5 query returns real evidence or explicit provider failure, with no manual visit to the legacy UI.
3. Esports default instructions and capabilities applied to new sessions, not solely a cosmetic change.
4. Esports workspace/navigation replaces general feature directory; no inherited branding or unnecessary permissions.
5. Real-device installation, cold startup, data retrieval and report generation verified. No claim of complete historical coverage without evidence.

Current migration build is an integration milestone, not proof that the product surface or full esports query coverage is complete.
