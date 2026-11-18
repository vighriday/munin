package app.munin.core.common

/**
 * A typed result for expected outcomes — success or a modelled [MuninError].
 * Layers return `AppResult`; they do not throw across boundaries.
 */
sealed interface AppResult<out T> {
    data class Success<out T>(val data: T) : AppResult<T>

    data class Failure(val error: MuninError) : AppResult<Nothing>
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> =
    when (this) {
        is AppResult.Success -> AppResult.Success(transform(data))
        is AppResult.Failure -> this
    }

inline fun <T> AppResult<T>.onSuccess(action: (T) -> Unit): AppResult<T> {
    if (this is AppResult.Success) action(data)
    return this
}

inline fun <T> AppResult<T>.onFailure(action: (MuninError) -> Unit): AppResult<T> {
    if (this is AppResult.Failure) action(error)
    return this
}

fun <T> AppResult<T>.getOrNull(): T? = (this as? AppResult.Success)?.data

/** True when this result is a modelled failure — lets callers act on a failed write without a `when`. */
val AppResult<*>.isFailure: Boolean get() = this is AppResult.Failure

fun <T> T.asSuccess(): AppResult<T> = AppResult.Success(this)

fun MuninError.asFailure(): AppResult<Nothing> = AppResult.Failure(this)
