package app.munin.core.routing

import app.munin.core.model.SensitivityLevel

/**
 * Decides where each AI request runs, by whose data it carries.
 *
 * The user's own data stays on the device. A creator's words may use the cloud when the user allows
 * it, the topic is known not to be sensitive, and the cloud does the job better. Pixels never leave.
 * The first matching rule wins:
 *
 * 1. Excluded content is refused.
 * 2. Pixels, and tasks that exist to protect the cloud (the sensitivity screen), stay on the device.
 * 3. Sensitive or personal content stays on the device. Content whose sensitivity is unknown is
 *    screened on the device first when it could otherwise use the cloud; if it can't be screened, it
 *    stays.
 * 4. Sealed mode keeps everything on the device.
 * 5. The user's own data stays on the device. In Boost, when no on-device model can serve it now or
 *    later, a minimizable task may send its minimized form to the cloud.
 * 6. The creator's words: deferred in the background on a metered network when no model can run
 *    there; chat in the cloud; translation cloud-first; languages Gemini Nano isn't validated for
 *    cloud-first when Gemma isn't installed; cloud only when no on-device model can serve it; too long
 *    for the on-device model cloud-first; otherwise on-device first.
 *
 * "On the device" falls back to the deterministic rules when no model can run, or waits for the
 * foreground when a model will be able to run there.
 */
object PrivacyRouter {
    fun route(r: RouteRequest): RouteDecision {
        if (r.sensitivity == SensitivityLevel.EXCLUDED) {
            return RouteDecision(Route.REFUSE, PayloadForm.NONE, listOf(ReasonCode.REFUSED_EXCLUDED))
        }
        // A pixel task stays on the device even if a caller labelled its parts as text.
        if (r.origin == DataOrigin.PIXELS || r.task.origin == DataOrigin.PIXELS) {
            return deviceOnly(r, ReasonCode.STAYED_PIXELS)
        }
        if (r.task.onDeviceOnly) return deviceOnly(r, ReasonCode.SCREENED_ON_DEVICE)
        when (r.sensitivity) {
            SensitivityLevel.SENSITIVE -> return deviceOnly(r, ReasonCode.STAYED_SENSITIVE)
            SensitivityLevel.PERSONAL -> return deviceOnly(r, ReasonCode.STAYED_PERSONAL)
            else -> Unit
        }
        if (!r.sensitivityKnown) {
            val couldUseCloud = r.origin == DataOrigin.CREATOR_TEXT && cloudUsable(r)
            return if (couldUseCloud && onDeviceUsable(r)) {
                RouteDecision(Route.SCREEN_FIRST, PayloadForm.NONE, listOf(ReasonCode.SCREEN_BEFORE_CLOUD))
            } else {
                deviceOnly(r, ReasonCode.STAYED_UNKNOWN_SENSITIVITY)
            }
        }
        if (r.mode == PrivacyMode.SEALED) return deviceOnly(r, ReasonCode.STAYED_SEALED)
        if (r.origin == DataOrigin.USER_PRIVATE || r.origin == DataOrigin.USER_AGGREGATE) return userData(r)
        return creatorText(r)
    }

    /** Rule 5: the user's own data. */
    private fun userData(r: RouteRequest): RouteDecision {
        val stay = ReasonCode.STAYED_PRIVATE_DATA
        if (r.mode != PrivacyMode.BOOST || onDeviceUsable(r) || laterInForeground(r)) return deviceOnly(r, stay)
        if (r.task.minimizable && cloudUsable(r)) {
            return RouteDecision(Route.ONLY_IN_CLOUD, PayloadForm.MINIMIZED, listOf(ReasonCode.CLOUD_MINIMIZED_BOOST))
        }
        return fallback(r, stay)
    }

    /** Rule 6: the creator's words, known not to be sensitive, in Balanced or Boost. */
    private fun creatorText(r: RouteRequest): RouteDecision {
        if (!cloudUsable(r)) return deviceOnly(r, ReasonCode.CLOUD_UNAVAILABLE)
        val gemmaReady = r.device.gemma.usable
        if (!r.device.foreground && !gemmaReady && r.device.metered) {
            return RouteDecision(Route.DEFER, PayloadForm.NONE, listOf(ReasonCode.DEFERRED_TO_FOREGROUND))
        }
        return when {
            r.task.multiTurn -> cloud(Route.ONLY_IN_CLOUD, ReasonCode.CLOUD_CHAT)
            r.task == AiTask.TRANSLATE -> cloud(Route.PREFER_IN_CLOUD, ReasonCode.CLOUD_TRANSLATION)
            !r.language.nanoValidated && !gemmaReady -> cloud(Route.PREFER_IN_CLOUD, ReasonCode.CLOUD_NANO_LANGUAGE)
            !onDeviceUsable(r) -> cloud(Route.ONLY_IN_CLOUD, ReasonCode.CLOUD_NO_ON_DEVICE_MODEL)
            r.estimatedTokens > onDeviceBudget(r) -> cloud(Route.PREFER_IN_CLOUD, ReasonCode.CLOUD_TOO_LONG)
            else -> RouteDecision(Route.PREFER_ON_DEVICE, PayloadForm.FULL, listOf(ReasonCode.ON_DEVICE_PREFERRED))
        }
    }

    private fun cloud(
        route: Route,
        reason: ReasonCode,
    ) = RouteDecision(route, PayloadForm.FULL, listOf(reason))

    /** On the device if a model can serve it now; otherwise later in the foreground, or the rules. */
    private fun deviceOnly(
        r: RouteRequest,
        reason: ReasonCode,
    ): RouteDecision =
        if (onDeviceUsable(r)) {
            RouteDecision(Route.ON_DEVICE_ONLY, PayloadForm.FULL, listOf(reason))
        } else {
            fallback(r, reason)
        }

    private fun fallback(
        r: RouteRequest,
        reason: ReasonCode,
    ): RouteDecision =
        if (laterInForeground(r)) {
            RouteDecision(Route.DEFER, PayloadForm.NONE, listOf(reason, ReasonCode.DEFERRED_TO_FOREGROUND))
        } else {
            RouteDecision(Route.RULES, PayloadForm.NONE, listOf(reason, ReasonCode.RULES_NO_MODEL))
        }

    /** Gemini Nano runs only in the foreground; Gemma runs anywhere. */
    private fun onDeviceUsable(r: RouteRequest): Boolean =
        (r.device.nano.usable && r.device.foreground) || r.device.gemma.usable

    /** In the background, a model that will be able to run once the app is open again. */
    private fun laterInForeground(r: RouteRequest): Boolean =
        !r.device.foreground &&
            (
                r.device.nano.usable ||
                    r.device.nano == EngineAvailability.DOWNLOADING ||
                    r.device.gemma == EngineAvailability.DOWNLOADING
            )

    private fun cloudUsable(r: RouteRequest): Boolean =
        r.mode != PrivacyMode.SEALED &&
            r.cloud.configured &&
            r.cloud.enabled &&
            r.cloud.budgetLeft > 0 &&
            r.device.online

    /** The input budget of the engine that would serve the request on the device. */
    private fun onDeviceBudget(r: RouteRequest): Int {
        val nanoServes =
            r.device.nano.usable &&
                r.device.foreground &&
                (r.language.nanoValidated || !r.device.gemma.usable)
        return if (nanoServes) r.nanoTokenBudget else r.gemmaTokenBudget
    }
}
