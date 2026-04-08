# kotlin-mc-world Plan

This document describes the target architecture for `kotlin-mc-world`: a fast, correct, idiomatic Kotlin Multiplatform library for reading and writing Minecraft world data.

The repository is currently named `kotlin-mca`, but this plan assumes the library should be renamed to `kotlin-mc-world` because its intended scope is broader than raw `.mca` region files.

The design is based on:

- review of the old JVM-only MCA code in `/Volumes/shared/[review]/mca`
- review of the local Paper-patched 1.21.11 server sources in `/Users/wabbit/ws/datatron/cc-plugin-main/minecraft-src/1.21.11/server-src`
- the current state of `kotlin-filesystem`
- the current state of `kotlin-compression`
- the current state of `kotlin-nbt`

## Review Of The Previous Draft

The first draft of this plan is now partially obsolete.

What changed:

- `kotlin-filesystem` now already provides most of the low-level file primitives `kotlin-mc-world` needs:
  - positional file IO with `Long` offsets
  - file size queries and truncation
  - file and directory sync
  - atomic temp-file replace
  - directory creation, listing, and walking
  - common binary readable/writable views with endian helpers
  - advisory range locks
  - preallocation and hole punching
  - optional memory mapping
- `kotlin-compression` now already provides a shared compression layer with capability reporting.
- `kotlin-nbt` now already provides:
  - KMP `commonMain` NBT model
  - `TAG_Long_Array`
  - SNBT parse/emit
  - named/raw byte-array serialization
  - compressed byte-array helpers
  - endian-aware common readers and writers

What is still missing or not yet aligned:

- `kotlin-nbt` now has a public scan / partial-read layer, but `kotlin-mc-world` still needs to validate that API against real chunk corpora and decide whether any richer visitor hooks are worth upstreaming later.
- `kotlin-compression` does not yet cover the full server-native target story:
  - no Linux target today
  - LZ4 exists now, but the exact cross-target wire-format story for Paper use still needs explicit verification

As a result, `kotlin-mc-world` should stop planning to invent its own generic filesystem/compression platform layer, and should instead build directly on these three libraries while being explicit about the remaining gaps.

## Goals

- Read and write modern Minecraft world storage correctly.
- Be idiomatic Kotlin KMP rather than a JVM API wrapped in `expect` / `actual`.
- Preserve unknown data where practical so round-trip editing is safe.
- Support fast scans, lazy decode, and efficient mutation without forcing full world materialization.
- Keep the public API stable while using the sibling libraries as the implementation substrate.

## Non-Goals

- Reimplement Mojang's full DFU pipeline in the core library.
- Mirror Mojang runtime classes exactly.
- Browser-first support.
- A single API that treats chunks, entities, POI, playerdata, and saved data as one undifferentiated blob.
- Rebuild a second filesystem or compression abstraction layer when dedicated sibling libraries already exist.

## Dependency Posture

`kotlin-mc-world` should use the sibling libraries directly:

- `kotlin-filesystem` for path, file, durability, locking, and optional mapping primitives
- `kotlin-compression` for compression codecs and capability reporting
- `kotlin-nbt` for NBT tree types and NBT serialization
- `kotlinx-io` for in-memory codec work and binary buffer utilities

The rule should be:

- do not re-abstract low-level capabilities unless `kotlin-mc-world` needs domain-specific semantics
- do wrap low-level APIs where region-file semantics are different from generic file semantics

Examples of acceptable thin wrappers:

- `RegionBlobStore`
- `RegionWriteTransaction`
- `RegionCompression`
- `ChunkScanReader`

Examples of abstractions that should not be recreated inside `kotlin-mc-world`:

- another generic `FileSystemBackend`
- another generic `CompressionCodec`
- another generic random-access file handle API

## Current Target Reality

Today, the common target set across the current sibling libraries is smaller than the long-term `kotlin-mc-world` vision.

### What The Dependencies Support Today

- `kotlin-filesystem`
  - `jvm`
  - `android`
  - `linuxX64`
  - `mingwX64`
  - `macosX64`
  - `macosArm64`
  - `iosArm64`
  - `iosSimulatorArm64`
- `kotlin-compression`
  - `jvm`
  - `android`
  - `mingwX64`
  - `macosX64`
  - `macosArm64`
  - `iosArm64`
  - `iosSimulatorArm64`
- `kotlin-nbt`
  - `jvm`
  - `android`
  - `mingwX64`
  - `macosX64`
  - `macosArm64`
  - `iosArm64`
  - `iosSimulatorArm64`

### Consequence For kotlin-mc-world

If `kotlin-mc-world` depends on all three libraries in `commonMain`, its realistic first release target set is:

- `jvm`
- `android`
- `mingwX64`
- `macosX64`
- `macosArm64`
- `iosArm64`
- `iosSimulatorArm64`

Additional native rollout still depends on sibling-library target expansion:

- `kotlin-compression` needs at least Linux support before server-native Linux is viable.
- `kotlin-nbt` needs a Linux native target before `kotlin-mc-world` can claim that host.

Recommended target rollout:

- Phase A: `jvm`, `android`, `mingwX64`, `macosX64`, `macosArm64`, `iosArm64`, `iosSimulatorArm64`
- Phase B: Linux, after both `kotlin-compression` and `kotlin-nbt` grow Linux-native backends

Important note:

- Windows should not be grouped with POSIX-style durability guarantees. It is a valid current target for format support, but its filesystem durability profile is still weaker in the areas that matter for crash-safe commit semantics.

## World Storage Boundaries

Modern world persistence is split across several storage domains:

- chunk data in `region/`
- entity chunk data in `entities/`
- POI data in `poi/`
- root world metadata in `level.dat`
- per-player NBT in `playerdata/`
- per-dimension saved data `.dat` files

The library should model those domains separately, while still offering a high-level world session API.

## Architectural Shape

Start as a single published artifact, `one.wabbit:kotlin-mc-world`, but keep strong internal package boundaries.

Recommended package layout:

- `one.wabbit.mcworld.region`
  - region coordinate math
  - region header model
  - region entry model
  - sector allocator
  - external `.mcc` handling
  - raw chunk blob IO
- `one.wabbit.mcworld.chunk`
  - chunk metadata model
  - section model
  - palette and packed-bit storage
  - chunk codecs by schema family
- `one.wabbit.mcworld.entity`
  - entity region storage codecs
- `one.wabbit.mcworld.poi`
  - POI region storage codecs
- `one.wabbit.mcworld.world`
  - world folder layout
  - dimensions
  - `level.dat`
  - player data
  - saved data files
- `one.wabbit.mcworld.session`
  - high-level read/write sessions
  - caching
  - transactions
  - batch jobs
- `one.wabbit.mcworld.nbt`
  - integration helpers over `kotlin-nbt`
  - chunk-field extraction helpers
  - unknown-field preservation helpers
  - thin adaptation helpers over `NBTScan` selections where chunk scan shapes are repetitive
- `one.wabbit.mcworld.internal.io`
  - MCA-specific binary helpers only
  - adapters over `BinaryReadableView` / `BinaryWritableView`
  - compression marker mapping
  - region header and sector-table codecs

If the codebase grows too large, these package boundaries can later become separate artifacts without changing the public concepts.

## KMP Strategy

The library should become KMP early, but it should be honest about what is coming from shared libraries versus what `kotlin-mc-world` itself owns.

### commonMain

Use:

- `kotlinx-io` for in-memory binary parsing and writing
- `kotlin-filesystem` for `Path`, `Filesystem`, `FileHandle`, and common binary views
- `kotlin-compression` for compression codecs
- `kotlin-nbt` for NBT structures and serialization

Public API guidance:

- exposing `kotlinx.io.files.Path` is acceptable
- exposing `FileHandle`, `MemoryMappedRegion`, or raw compression backend types is not
- public APIs should still be organized around world and chunk concepts, not transport details

### jvmMain

Do not build a second JVM filesystem stack inside `kotlin-mc-world`.

Instead:

- rely on the JVM backend already implemented in `kotlin-filesystem`
- add JVM-specific code only when it is truly domain-specific
- use capability checks rather than unconditional JVM branches where possible

### nativeMain

Likewise, `kotlin-mc-world` should consume the native behavior already provided by `kotlin-filesystem` and `kotlin-compression`, not recreate it.

### mmap

`mmap` is optional and capability-gated.

It should be used only for:

- read-mostly benchmarks
- carefully measured scan optimizations
- specialized region-header or large sequential read experiments

It should not be required for:

- correctness
- baseline read performance
- crash-safe write behavior

The default implementation should remain positional IO over `FileHandle`.

## Core Abstractions

### Storage Layer

Use the sibling libraries directly:

- `Filesystem.open(...)`
- `FileHandle.readAt(...)`
- `FileHandle.writeAt(...)`
- `BinaryReadableView` / `BinaryWritableView`
- `FileHandle.sync(...)`
- `Filesystem.atomicReplace(...)`
- `Filesystem.syncDirectory(...)`
- `Compression.compress(...)`
- `Compression.decompress(...)`

`kotlin-mc-world` should add only region-domain abstractions:

- `RegionBlobStore`
- `RegionWritePlanner`
- `RegionSectorAllocator`
- `RegionCompressionMarker`

### Region Layer

Core types:

- `RegionCoordinate`
- `ChunkCoordinate`
- `RegionLocalChunkIndex`
- `RegionHeader`
- `RegionEntry`
- `RegionSectorAllocator`
- `RegionBlobStore`

This layer should know:

- 8 KiB header layout
- location and timestamp tables
- sector math
- stub entries for oversized chunks
- external `.mcc` payload files
- corruption checks for invalid offsets, overlaps, and truncated data
- on-disk compression markers

This layer should not know:

- block states
- biome semantics
- entity schemas
- POI semantics

### Chunk Layer

Represent chunk data in typed form, not as raw `CompoundTag` everywhere.

Core types:

- `ChunkDataEnvelope`
  - chunk coordinate
  - data version
  - status
  - known top-level fields
  - preserved unknown top-level fields
- `ChunkSection`
  - section Y
  - block states container
  - biomes container
  - light arrays
  - preserved unknown fields
- `PaletteContainer<T>`
- `PackedIndexStorage`
- `BlockStateRef`
- `BiomeRef`
- `HeightmapData`

Unknown fields should generally be preserved as `Tag` subtrees, not dropped.

Raw binary subtree preservation is a nice-to-have optimization for opaque tooling, not a prerequisite for the first safe typed model.

### World Layer

Core types:

- `WorldDirectory`
- `DimensionDirectory`
- `WorldSession`
- `DimensionSession`
- `ChunkStore`
- `EntityChunkStore`
- `PoiStore`
- `PlayerDataStore`
- `SavedDataStore`

The goal is to make common workflows obvious:

- scan chunks matching a predicate
- fetch a chunk lazily
- mutate a few blocks
- write back only touched chunks
- update `level.dat` or player data independently

## Filesystem Strategy

`kotlin-filesystem` is now the real storage substrate.

Required usage patterns:

- open region files with `Filesystem.open(path, OpenOptions.readWrite(...))`
- use `readAt` / `writeAt` for all normal region IO
- use `BinaryReadableView` / `BinaryWritableView` helpers for header parsing and serialization instead of rebuilding endian primitives locally
- use `truncate`, `preallocate`, and `punchHole` only when capability-gated and justified
- use `handle.sync(...)` and `Filesystem.syncDirectory(...)` for durability
- use `Filesystem.atomicReplace(...)` for external `.mcc` payload commits and other replace-style writes
- use `Filesystem.capabilities()` to gate optional optimizations

Optional usage patterns:

- `tryLock` / `lock` for cross-process coordination if enabled by policy
- `map(...)` only when memory mapping is supported and benchmark-proven

The primary concurrency model should still be:

- one writer actor per region file
- parallel reads across regions
- parallel writes across different regions

Do not rely on file locks for ordinary in-process correctness.

Durability expectations must be capability-aware:

- strong crash-safe commit semantics require `fullSync`, `atomicReplace`, and directory sync behavior that is truly supported, not merely emulated
- POSIX hosts are the reference for strongest guarantees
- Windows and Android should be treated as weaker durability profiles until proven otherwise

## Compression Strategy

`kotlin-compression` is now the shared compression layer.

Required on-disk support:

- `NONE`
- `GZIP`
- `ZLIB`

Useful internal support:

- `DEFLATE_RAW` for helper codecs or experiments, if needed

Not region-file requirements:

- `ZSTD`
- `LZMA`

Region compression mapping should be explicit and centralized:

- Anvil GZIP marker -> `CompressionFormat.GZIP`
- Anvil ZLIB marker -> `CompressionFormat.ZLIB`
- uncompressed marker -> no compression
- Paper LZ4 marker -> `CompressionFormat.LZ4`, with the exact wire format documented and validated against real Paper data

Important note:

- `CompressionFormat.LZ4` now exists in `kotlin-compression`, but `kotlin-mc-world` should not assume Paper compatibility is finished until cross-target interoperability and real-world Paper vectors are verified

## Relationship To kotlin-nbt

`kotlin-nbt` is no longer a foundational blocker in the way the first draft assumed.

Already available:

- `TAG_Long_Array`
- compressed NBT byte-array helpers
- SNBT parse and emit
- commonMain binary reader and writer
- big-endian and little-endian support
- public scan and partial-read APIs via `NBTScan`
- public selective field extraction helpers via `nbtSelection { ... }` and `selectNamed(...)`
- scan quota accounting for depth and byte budgets
- `mingwX64`
- Apple-native targets (`macosX64`, `macosArm64`, `iosArm64`, `iosSimulatorArm64`)

Still needed for the best `kotlin-mc-world` implementation:

- sample-based compatibility tests against modern chunk payloads
- Linux native target expansion if that host is a release goal
- optional richer visitor-style scan hooks only if the current selection API proves too narrow in benchmarks or ergonomics

This changes the plan in two ways:

- typed chunk decode can start now
- fast targeted scan mode can also start now on top of the public scan APIs
- upstream NBT work should now be driven by benchmark or ergonomics gaps, not by a missing public scan surface

So the right sequencing is:

- build read-correct decoded chunk support against current `kotlin-nbt`
- build chunk scan mode directly on `NBTScan` and `nbtSelection`
- only upstream extra scan APIs if real chunk workloads show a clear gap

## Reading Model

Support three read modes.

### 1. Scan

Fast metadata scan with minimal allocation.

Used for:

- chunk existence
- timestamps
- `DataVersion`
- `Status`
- chunk coordinate validation
- section presence
- rough stats

Implementation note:

- first version should use `NBTScan` and partial selection to avoid full materialization for common metadata reads
- the target end state is selective traversal, not full materialization

### 2. Raw

Return the region blob and raw NBT payload for callers who want custom handling.

Used for:

- tools
- migration experiments
- debugging
- opaque pass-through workflows

### 3. Decoded

Return typed chunk structures with lazy section decode.

Used for:

- world editors
- analysis tools
- transforms

## Writing Model

Writes must be crash-safe and region-aware.

That guarantee is strongest on hosts where the required filesystem capabilities are actually supported. On hosts where atomic replace or directory sync are only emulated or unavailable, `kotlin-mc-world` should surface that as a weaker durability profile rather than pretending the guarantees are identical.

Rules:

- serialize new chunk payload completely before touching the header
- write data sectors first
- then update the header
- for oversized chunks, write external temp files first and rename on commit
- free old sectors only after the new header is durable
- never partially overwrite existing chunk payloads in place

For session-level APIs:

- batch writes by region file
- serialize writes per region
- allow parallel writes across different region files

## Correctness Rules

The library should enforce these invariants:

- chunk slot and NBT `xPos` / `zPos` must agree
- invalid or unknown compression markers must fail clearly unless a compatibility profile says otherwise
- `DataVersion` must be surfaced on every decoded chunk
- unsupported future versions must be configurable:
  - fail
  - opaque pass-through
  - best-effort decode
- region header offsets must be validated against file length
- overlapping allocations must be treated as corruption
- unknown fields must not be dropped by default
- read and write paths must preserve palette semantics and packed bit ordering exactly

## Performance Strategy

### General

- Prefer primitive arrays and indices over per-block objects.
- Avoid turning every chunk into `Map<String, Tag>` graphs when the caller only needs a few fields.
- Use copy-on-write for mutable sections.
- Cache region headers and opened region handles in sessions.
- Capability-gate expensive optimizations instead of assuming they exist everywhere.

### Section Representation

For block states and biomes:

- keep packed storage plus palette for read-only views
- decode individual indices on demand
- switch to mutable dense or mutable packed representation only on first mutation

### IO

- Default to positional IO through `FileHandle`.
- Read only the sectors required for the requested chunk.
- Keep the first 8 KiB header cached in primitive arrays.
- Group writes by region to reduce allocator churn and header rewrites.
- Treat `mmap`, preallocation, and hole punching as optional optimizations, not the baseline design.

## Codec Compatibility Strategy

Support three compatibility profiles:

### Vanilla Strict

- only known vanilla region compression formats
- only supported schema families
- fail on unsupported future data versions

### Paper Compatible

- vanilla support
- Paper extras such as LZ4 and known Paper-added fields
- external chunk semantics aligned with current Paper behavior where practical

Note:

- this profile is not complete until the exact Paper LZ4 wire format is verified across the supported targets and against real Paper region data

### Opaque Pass-Through

- minimal validation
- preserve unknown fields and payload structure
- useful for tooling and format migration

## Suggested Public API Shape

Examples of target entry points:

```kotlin
interface WorldSession : AutoCloseable {
    fun overworld(): DimensionSession
    fun dimension(id: String): DimensionSession?
}

interface DimensionSession {
    fun chunks(): ChunkStore
    fun entities(): EntityChunkStore
    fun poi(): PoiStore
}

interface ChunkStore {
    fun scan(visitor: ChunkScanVisitor)
    fun readChunk(x: Int, z: Int, mode: ChunkReadMode = ChunkReadMode.Decoded): ChunkHandle?
    fun writeChunk(chunk: ChunkHandle)
}
```

Important rule:

- public APIs should expose high-level intent
- internal APIs can remain more specialized and performance-driven

## Testing Strategy

Testing needs to be built around real-world corpora and differential checks.

### Unit Tests

- region index math
- sector allocation
- packed bit storage
- palette encode/decode
- compression marker mapping
- external chunk stub handling

### Corpus Tests

Use sample worlds and raw region files covering:

- empty region files
- sparse region files
- large chunks
- oversized external chunks
- different dimension folders
- corrupted headers
- Paper worlds

### Differential Tests

Compare:

- decode results against Mojang/Paper behavior on known files
- re-encoded output against original chunks when no mutation occurred
- block reads against extracted known values

### Property Tests

- palette round-trip
- block state storage round-trip
- sector allocator invariants
- chunk write then read equals original typed representation

### Performance Benchmarks

Track:

- scan throughput
- decoded read throughput
- single-chunk write latency
- batch rewrite throughput
- memory usage during scans

## Dependency Checklist

### Already In Place

- [x] `kotlin-filesystem` provides positional file IO.
- [x] `kotlin-filesystem` provides file and directory sync.
- [x] `kotlin-filesystem` provides atomic replace helpers.
- [x] `kotlin-filesystem` provides common binary readable/writable views with endian helpers.
- [x] `kotlin-filesystem` provides optional locks, preallocation, hole punching, and memory mapping.
- [x] `kotlin-compression` provides `GZIP`, `ZLIB`, `DEFLATE_RAW`, and `LZ4`.
- [x] `kotlin-compression` already has a `mingwX64` target.
- [x] `kotlin-nbt` provides `TAG_Long_Array`.
- [x] `kotlin-nbt` provides compressed NBT byte-array helpers.
- [x] `kotlin-nbt` provides commonMain binary NBT codecs.
- [x] `kotlin-nbt` provides public scan and partial-read APIs.
- [x] `kotlin-nbt` provides selective field extraction helpers.
- [x] `kotlin-nbt` provides scan size/depth quota accounting.
- [x] `kotlin-nbt` already has a `mingwX64` target.
- [x] `kotlin-nbt` already has Apple-native targets.

### Still Needed

- [ ] `kotlin-nbt` Linux native target if Linux-native support matters
- [ ] `kotlin-compression` cross-target LZ4 interoperability verification for Paper-style usage
- [ ] `kotlin-compression` Linux target if server-native Linux matters

## Phase Plan

### Phase 0: Realign To The New Dependency Stack

- [ ] Convert the current `kotlin-mca` repository to the `kotlin-mc-world` artifact and KMP layout.
- [ ] Add `kotlin-filesystem` as the storage dependency.
- [ ] Add `kotlin-compression` as the compression dependency.
- [ ] Move `kotlin-nbt` into `commonMain` usage.
- [ ] Decide whether `Path` is part of the public API surface.
- [ ] Set the initial `kotlin-mc-world` target set to the real common denominator of its dependencies.

### Phase 1: Raw Region Storage

- [ ] Implement region coordinate math.
- [ ] Implement header parse and serialize on top of `BinaryReadableView` / `BinaryWritableView`.
- [ ] Implement location and timestamp tables.
- [ ] Implement raw chunk blob read via `FileHandle.readAt`.
- [ ] Implement raw chunk blob write via `FileHandle.writeAt`.
- [ ] Implement region corruption validation.
- [ ] Implement external `.mcc` oversized chunk support.
- [ ] Centralize region compression marker mapping to `kotlin-compression`.

### Phase 2: Crash-Safe Commit Flow

- [ ] Implement durable region write ordering.
- [ ] Define capability-based durability profiles.
- [ ] Use file sync and directory sync correctly.
- [ ] Use atomic replace for external chunk payloads.
- [ ] Add capability-gated preallocation hooks.
- [ ] Add capability-gated lock policy hooks.
- [ ] Document weaker guarantees on hosts where atomic replace or directory sync are emulated or unsupported.
- [ ] Add no-corruption commit tests for interrupted write scenarios where practical.

### Phase 3: Baseline Chunk Decode

- [ ] Define `ChunkDataEnvelope`.
- [ ] Define `ChunkSection`.
- [ ] Implement packed palette storage.
- [ ] Implement lazy block-state access.
- [ ] Implement lazy biome access.
- [ ] Preserve unknown chunk and section fields.
- [ ] Add read-only decoded chunk API.

### Phase 4: Scan API

- [ ] Add an initial scan mode on top of `NBTScan` and `nbtSelection`.
- [ ] Define the minimal chunk metadata selections for `DataVersion`, `Status`, `xPos`, `zPos`, sections, and entities/POI variants.
- [ ] Extract `DataVersion`, `Status`, `xPos`, `zPos`, section list, and timestamp.
- [ ] Validate chunk coordinate against region slot.
- [ ] Add benchmark comparisons between `NBTScan`-based selection and full-tree decode on real worlds.
- [ ] Upstream additional scan hooks to `kotlin-nbt` only if the benchmarked gaps are material.
- [ ] Benchmark scan throughput on real worlds.

### Phase 5: Mutation And Write-Back

- [ ] Add copy-on-write mutable sections.
- [ ] Implement chunk serialization from the typed model.
- [ ] Preserve untouched unknown fields on write.
- [ ] Batch writes per region.
- [ ] Add crash-safe commit flow for ordinary chunk rewrites.
- [ ] Add no-op round-trip tests.

### Phase 6: World-Level APIs

- [ ] Implement world folder discovery.
- [ ] Implement dimension discovery.
- [ ] Implement `level.dat` read and write helpers.
- [ ] Implement `playerdata` read and write helpers.
- [ ] Implement saved-data `.dat` helpers.
- [ ] Implement entities region storage.
- [ ] Implement POI region storage.

### Phase 7: Compatibility Profiles

- [ ] Add `VanillaStrict` profile.
- [ ] Add `PaperCompatible` profile.
- [ ] Add `OpaquePassThrough` profile.
- [ ] Define behavior for unsupported future `DataVersion`.
- [ ] Document all known profile differences.
- [ ] Finish Paper profile only after the LZ4 wire format is verified against real Paper data and across supported targets.

### Phase 8: Hardening

- [ ] Add corruption-recovery helpers for damaged headers.
- [ ] Add differential tests against Mojang/Paper outputs.
- [ ] Add world corpus tests for real saves.
- [ ] Add property tests around allocators and palette storage.
- [ ] Add benchmark suite.

### Phase 9: Target Expansion

- [ ] Expand `kotlin-nbt` target matrix where needed for Windows or Linux.
- [ ] Expand `kotlin-compression` target matrix where needed.
- [ ] Turn on additional native `kotlin-mc-world` targets only when the dependency stack is actually ready.
- [ ] Validate durability behavior per host platform before claiming support.

## Immediate Next Steps

The most pragmatic next implementation sequence is:

1. Rename the library to `kotlin-mc-world`, convert the current repo layout to KMP, and wire in the three sibling libraries directly.
2. Build raw region read/write and header validation on top of `kotlin-filesystem`.
3. Build typed chunk decode on top of current `kotlin-nbt`.
4. Add a first scan API on top of `NBTScan` and `nbtSelection`.
5. Improve scan performance and upstream any additional NBT scan hooks only if benchmarks justify it.

## Open Questions

- Should `Path` be public in the world/session API, or only used at construction boundaries?
- Is Linux native support a real product requirement, or is JVM on Linux sufficient?
- Is Paper LZ4 support required for the first useful release, or can it be deferred behind the compatibility profiles?
