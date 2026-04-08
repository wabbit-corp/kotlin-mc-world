# Module kotlin-mca

`kotlin-mca` is a JVM library scaffold for reading and writing Minecraft Anvil region files (`.mca`).

It complements `kotlin-nbt`: region files describe where chunk payloads live on disk, and those payloads are typically compressed NBT.

## What It Currently Provides

- Anvil region constants such as sector and header sizes
- helpers for computing region-local chunk positions
- a minimal, buildable standalone project setup for future MCA parsing and writing APIs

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

check(MCA.SECTOR_BYTES == 4096)
check(MCA.HEADER_BYTES == 8192)

val index = MCA.chunkIndex(5, 2)
check(index == 69)

val local = MCA.regionLocalChunkPosition(globalChunkX = -1, globalChunkZ = 64)
check(local.x == 31)
check(local.z == 0)
```

## Notes

- An Anvil region contains a 32x32 chunk grid.
- The file header occupies two sectors: one table for chunk locations and one table for timestamps.
- More complete chunk I/O APIs can be layered on top of this scaffold without changing the package or publishing setup.
