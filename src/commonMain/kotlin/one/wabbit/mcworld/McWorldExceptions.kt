package one.wabbit.mcworld

open class McWorldException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

open class McWorldFormatException(
    message: String,
    cause: Throwable? = null,
) : McWorldException(message, cause)

class WorldDataFormatException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)

class WorldJournalFormatException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)
