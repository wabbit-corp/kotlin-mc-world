package one.wabbit.mcworld.compat

import one.wabbit.mcworld.McWorldException
import one.wabbit.mcworld.region.RegionCompression

enum class FutureDataVersionBehavior {
    ALLOW,
    REJECT,
}

enum class UnknownFieldHandling {
    PRESERVE,
}

class WorldCompatibilityException(
    message: String,
    cause: Throwable? = null,
) : McWorldException(message, cause)

data class WorldCompatibilityProfile(
    val id: String,
    val description: String,
    val futureDataVersionBehavior: FutureDataVersionBehavior,
    val maxSupportedDataVersion: Int?,
    val allowedRegionCompressions: Set<RegionCompression>,
    val unknownFieldHandling: UnknownFieldHandling = UnknownFieldHandling.PRESERVE,
    val preferredWriteCompression: RegionCompression = RegionCompression.ZLIB,
) {
    fun validateDataVersion(
        dataVersion: Int?,
        context: String,
    ) {
        if (dataVersion == null || futureDataVersionBehavior != FutureDataVersionBehavior.REJECT) {
            return
        }
        val ceiling = maxSupportedDataVersion ?: return
        if (dataVersion > ceiling) {
            throw WorldCompatibilityException(
                "$context uses future DataVersion $dataVersion, but profile '$id' only supports up to $ceiling",
            )
        }
    }

    fun validateReadCompression(
        compression: RegionCompression,
        context: String,
    ) {
        if (compression !in allowedRegionCompressions) {
            throw WorldCompatibilityException(
                "$context uses $compression region compression, which is not allowed by profile '$id'",
            )
        }
    }

    fun validateWriteCompression(
        compression: RegionCompression,
        context: String,
    ) = validateReadCompression(compression, context)
}

object WorldCompatibilityProfiles {
    // Paper 1.21.11 local sources report DataVersion 4671 in DetectedVersion.BUILT_IN.
    const val CURRENT_SUPPORTED_DATA_VERSION: Int = 4671

    val VanillaStrict: WorldCompatibilityProfile =
        WorldCompatibilityProfile(
            id = "vanilla-strict",
            description = "Vanilla-compatible region compression and strict rejection of future DataVersion values.",
            futureDataVersionBehavior = FutureDataVersionBehavior.REJECT,
            maxSupportedDataVersion = CURRENT_SUPPORTED_DATA_VERSION,
            allowedRegionCompressions = setOf(RegionCompression.GZIP, RegionCompression.ZLIB, RegionCompression.NONE),
            preferredWriteCompression = RegionCompression.ZLIB,
        )

    val PaperCompatible: WorldCompatibilityProfile =
        WorldCompatibilityProfile(
            id = "paper-compatible",
            description = "Paper-style region compression including LZ4, while still rejecting future DataVersion values.",
            futureDataVersionBehavior = FutureDataVersionBehavior.REJECT,
            maxSupportedDataVersion = CURRENT_SUPPORTED_DATA_VERSION,
            allowedRegionCompressions = RegionCompression.entries.toSet(),
            preferredWriteCompression = RegionCompression.ZLIB,
        )

    val OpaquePassThrough: WorldCompatibilityProfile =
        WorldCompatibilityProfile(
            id = "opaque-pass-through",
            description = "Best-effort preservation of unknown fields inside supported structures, while allowing future DataVersion values when the library can still parse the known layout.",
            futureDataVersionBehavior = FutureDataVersionBehavior.ALLOW,
            maxSupportedDataVersion = null,
            allowedRegionCompressions = RegionCompression.entries.toSet(),
            preferredWriteCompression = RegionCompression.ZLIB,
        )
}
