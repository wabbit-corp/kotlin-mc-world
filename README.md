# kotlin-mca

`kotlin-mca` is a JVM library scaffold for working with Minecraft Anvil region files (`.mca`).

It is intended to sit one level above [`kotlin-nbt`](https://github.com/wabbit-corp/kotlin-nbt): region files manage chunk storage, offsets, timestamps, and compression, while chunk payloads ultimately decode to NBT.

The initial project scaffold currently provides:

- the standard standalone `one.wabbit` library build and publishing setup
- core Anvil region constants
- helpers for mapping global chunk coordinates to a region-local slot

## Installation

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("one.wabbit:kotlin-mca:0.1.0+dev-SNAPSHOT")
}
```

## Quick Start

```kotlin
import one.wabbit.mca.MCA

check(MCA.HEADER_BYTES == 8192)
check(MCA.chunkIndex(0, 0) == 0)
check(MCA.chunkIndex(31, 31) == 1023)

val local = MCA.regionLocalChunkPosition(globalChunkX = -1, globalChunkZ = 32)
check(local.x == 31)
check(local.z == 0)
```

## Relationship To NBT

An MCA region file is a container format around chunk payloads. Those payloads are typically compressed NBT blobs, so this project depends on `kotlin-nbt` and is intended to build region-file APIs around it.

## API Reference

Published API docs are available at:

- [https://wabbit-corp.github.io/kotlin-mca/](https://wabbit-corp.github.io/kotlin-mca/)

## Licensing

This project is licensed under the GNU Affero General Public License v3.0 (AGPL-3.0) for open source use.

For commercial use, contact Wabbit Consulting Corporation at `wabbit@wabbit.one`.

## Contributing

Before contributions can be merged, contributors need to agree to the repository CLA.
