# Living World v2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans. Independent domains may be delegated without shared edits.

**Goal:** Implement task10 against PR114 without changing main or a production world.
**Architecture:** Extend existing resident/profession executors and MiniMax economic APIs. Keep one physical inventory and native MCA schedule; additive SavedData only. Unsupported external APIs fail closed with observable reasons.
**Tech Stack:** MC1.20.1 / Forge47.4.10 / Java17 / Gradle8.8.
**Spec:** docs/LIVING_WORLD_V2_TASK_RU.md (authoritative supplied request).

## Global Constraints
- Base976513afb79a498731879cf2668fb9ab06050902; branch codex/living-world-v2.
- Work=Kingdom; free life/families=MCA; optional Player2NPC/Living Villages only after actual API compatibility evidence.
- No free goods/money/animals, no offline production, no world-wide tick scans, no direct bank/warehouse/contract rewrites.
- Nika owns visuals/catalogue/localization. Codex exposes server operations and uses existing48 schematics.
- One final comprehensive verification, Draft PR and downloadable JAR; no production-world modifications.

## Review Focus
- Inventory rejection/full output/chunk unload: no item duplication, no charge on failed placements.
- Restart at work/payment/lease boundary: preserve UUID, ownership, job and actual physical stock; ambiguous money operations fail closed.
- Two miners/workers target same block: serialized server authority and bounded reservation, no double loot.
- MCA follow/chore/night shifts and optional mod absence: exclusive movement, no fallback fixed MCA hours.
- Existing claims and third-party village identities: link legal records without destructive merge of property/population.

### Task1: Worksites/mining/geology
Files: npc/KingdomMine*.java, new npc/KingdomGeologist*.java, matching tests.
- [ ] Read current plans/settings and TFC adapters; pin dimension/section/floor boundaries and save migration in tests.
- [ ] Extend bounded configurable shafts, zero-based five-layer floors, 3x3+ galleries/branches, work reservations and native local prospecting.
- [ ] Run focused tests; preserve real tools/loot/support costs; record real API limits.

### Task2: Primary production
Files: npc/KingdomTfcForestry.java, KingdomFarmWorker.java, KingdomLivestock*.java and focused tests.
- [ ] Pin real TFC tool/crop/season/animal APIs and rejection paths before changes.
- [ ] Complete physical harvesting/replanting/feeding/production using available native APIs; no virtual outputs.
- [ ] Verify focused behavior and report missing equipment/API explicitly.

### Task3: Crafting/construction
Files: npc/KingdomTfc*Work.java, KingdomNpcWorkshop*.java, KingdomConstruction*.java, focused tests.
- [ ] Verify native recipes/equipment and48-schematic importer, persistent progress, rights and placement rejection.
- [ ] Repair native operations and real-material delivery; use actual fuel and recipe predicates.
- [ ] Run focused tests; expose any unsupported registered craft as blocked instead of manufacturing.

### Task4: Autonomous development/managers
Files: npc/KingdomResidentLife.java plus new bounded autonomy services, focused tests.
- [ ] Read MiniMax manager, physical purchase, tenancy, payroll and construction APIs; pin budget/owner/idempotency boundaries.
- [ ] Connect loaded-resident work search/needs and budgeted enterprise development/manager actions through existing APIs.
- [ ] Verify insufficient budget, old saves/restart, lack of rights, no duplicate hiring/purchases; report unavailable credit/lease APIs.

### Task5: Integrated server services and settlement identity
Files: new npc/KingdomLivingWorldService.java, state/KingdomSettlementDirectory.java adapter, profession registry/mod dispatch and tests.
- [ ] Add owner-checked enterprise hiring and skill/career APIs for Nika; retain original MCA interaction.
- [ ] Connect loaded workers on bounded existing scheduling cadence; track actual work/experience and expose truthful contract units.
- [ ] Link MCA/external settlement UUIDs to one legal Kingdom ID, preserving property/residents and rejecting conflicting links.
- [ ] Preserve three-tier economic APIs and64-chunk initial hamlet; report unsupported third-party capabilities.

### Task6: Integrated acceptance and publication
Files: validation/npc-runtime fixtures, docs/LIVING_WORLD_V2_REPORT_RU.md, CI artifact workflow if needed.
- [ ] Review all edits, run one clean test/build + static checks after integration; record baseline failures separately.
- [ ] Run isolated current Forge/TFC/Create/MCA scenarios and restart using only disposable worlds and accepted test EULA.
- [ ] Create one Draft PR based on integration/kingdom-v2-wave1, publish exact-commit JAR +SHA256, list verified and blocked requirements individually.
