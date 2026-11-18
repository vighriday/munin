package app.munin.core.common

/**
 * The typed domain-error hierarchy. Expected failures are represented as data, not
 * thrown across layers; unexpected ones are wrapped in [Unexpected] with a cause.
 */
sealed class MuninError(
    open val description: String?,
    open val cause: Throwable? = null,
) {
    data class Storage(override val description: String?, override val cause: Throwable? = null) :
        MuninError(description, cause)

    data class Crypto(override val description: String?, override val cause: Throwable? = null) :
        MuninError(description, cause)

    data class Capture(override val description: String?, override val cause: Throwable? = null) :
        MuninError(description, cause)

    data class Extraction(override val description: String?, override val cause: Throwable? = null) :
        MuninError(description, cause)

    data class Permission(override val description: String?) : MuninError(description)

    data class NotFound(override val description: String?) : MuninError(description)

    data class Unexpected(override val description: String?, override val cause: Throwable? = null) :
        MuninError(description, cause)
}
