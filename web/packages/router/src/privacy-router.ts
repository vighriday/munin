// The privacy policy, ported rule for rule from core-routing's PrivacyRouter.kt. Both routers must give exactly the
// decisions pinned in shared/routing-vectors.json.

import {
    AI_TASK_TRAITS,
    AiTask,
    DataOrigin,
    EngineAvailability,
    PayloadForm,
    PrivacyMode,
    ReasonCode,
    Route,
    SensitivityLevel,
    usable,
    type RouteDecision,
    type RouteRequest,
} from "./routing-types.ts";

/**
 * Decides where each AI request runs, by whose data it carries.
 *
 * The user's own data stays on the device. A creator's words may use the cloud when the user allows it, the topic is
 * known not to be sensitive, and the cloud does the job better. Pixels never leave. The first matching rule wins:
 *
 * 1. Excluded content is refused.
 * 2. Pixels, and tasks that exist to protect the cloud (the sensitivity screen), stay on the device.
 * 3. Sensitive or personal content stays on the device. Content whose sensitivity is unknown is screened on the
 *    device first when it could otherwise use the cloud; if it can't be screened, it stays.
 * 4. Sealed mode keeps everything on the device.
 * 5. The user's own data stays on the device. In Boost, when no on-device model can serve it now or later, a
 *    minimizable task may send its minimized form to the cloud.
 * 6. The creator's words: deferred in the background on a metered network when no model can run there; chat in the
 *    cloud; translation cloud-first; languages Gemini Nano isn't validated for cloud-first when Gemma isn't
 *    installed; cloud only when no on-device model can serve it; too long for the on-device model cloud-first;
 *    otherwise on-device first.
 *
 * "On the device" falls back to the deterministic rules when no model can run, or waits for the foreground when a
 * model will be able to run there.
 */
export const PrivacyRouter = Object.freeze({
    route(r: RouteRequest): RouteDecision {
        if (r.sensitivity === SensitivityLevel.EXCLUDED) {
            return decision(Route.REFUSE, PayloadForm.NONE, [ReasonCode.REFUSED_EXCLUDED]);
        }
        const task = AI_TASK_TRAITS[r.task];
        // A pixel task stays on the device even if a caller labelled its parts as text.
        if (r.origin === DataOrigin.PIXELS || task.origin === DataOrigin.PIXELS) {
            return deviceOnly(r, ReasonCode.STAYED_PIXELS);
        }
        if (task.onDeviceOnly) return deviceOnly(r, ReasonCode.SCREENED_ON_DEVICE);
        if (r.sensitivity === SensitivityLevel.SENSITIVE) return deviceOnly(r, ReasonCode.STAYED_SENSITIVE);
        if (r.sensitivity === SensitivityLevel.PERSONAL) return deviceOnly(r, ReasonCode.STAYED_PERSONAL);
        if (!r.sensitivityKnown) {
            const couldUseCloud = r.origin === DataOrigin.CREATOR_TEXT && cloudUsable(r);
            return couldUseCloud && onDeviceUsable(r)
                ? decision(Route.SCREEN_FIRST, PayloadForm.NONE, [ReasonCode.SCREEN_BEFORE_CLOUD])
                : deviceOnly(r, ReasonCode.STAYED_UNKNOWN_SENSITIVITY);
        }
        if (r.mode === PrivacyMode.SEALED) return deviceOnly(r, ReasonCode.STAYED_SEALED);
        if (r.origin === DataOrigin.USER_PRIVATE || r.origin === DataOrigin.USER_AGGREGATE) return userData(r);
        return creatorText(r);
    },
});

/** Rule 5: the user's own data. */
function userData(r: RouteRequest): RouteDecision {
    const stay = ReasonCode.STAYED_PRIVATE_DATA;
    if (r.mode !== PrivacyMode.BOOST || onDeviceUsable(r) || laterInForeground(r)) return deviceOnly(r, stay);
    if (AI_TASK_TRAITS[r.task].minimizable && cloudUsable(r)) {
        return decision(Route.ONLY_IN_CLOUD, PayloadForm.MINIMIZED, [ReasonCode.CLOUD_MINIMIZED_BOOST]);
    }
    return fallback(r, stay);
}

/** Rule 6: the creator's words, known not to be sensitive, in Balanced or Boost. */
function creatorText(r: RouteRequest): RouteDecision {
    if (!cloudUsable(r)) return deviceOnly(r, ReasonCode.CLOUD_UNAVAILABLE);
    const gemmaReady = usable(r.device.gemma);
    if (!r.device.foreground && !gemmaReady && r.device.metered) {
        return decision(Route.DEFER, PayloadForm.NONE, [ReasonCode.DEFERRED_TO_FOREGROUND]);
    }
    if (AI_TASK_TRAITS[r.task].multiTurn) return cloud(Route.ONLY_IN_CLOUD, ReasonCode.CLOUD_CHAT);
    if (r.task === AiTask.TRANSLATE) return cloud(Route.PREFER_IN_CLOUD, ReasonCode.CLOUD_TRANSLATION);
    if (!r.language.nanoValidated && !gemmaReady) return cloud(Route.PREFER_IN_CLOUD, ReasonCode.CLOUD_NANO_LANGUAGE);
    if (!onDeviceUsable(r)) return cloud(Route.ONLY_IN_CLOUD, ReasonCode.CLOUD_NO_ON_DEVICE_MODEL);
    if (r.estimatedTokens > onDeviceBudget(r)) return cloud(Route.PREFER_IN_CLOUD, ReasonCode.CLOUD_TOO_LONG);
    return decision(Route.PREFER_ON_DEVICE, PayloadForm.FULL, [ReasonCode.ON_DEVICE_PREFERRED]);
}

function decision(route: Route, payload: PayloadForm, reasons: readonly ReasonCode[]): RouteDecision {
    return { route, payload, reasons };
}

function cloud(route: Route, reason: ReasonCode): RouteDecision {
    return decision(route, PayloadForm.FULL, [reason]);
}

/** On the device if a model can serve it now; otherwise later in the foreground, or the rules. */
function deviceOnly(r: RouteRequest, reason: ReasonCode): RouteDecision {
    return onDeviceUsable(r) ? decision(Route.ON_DEVICE_ONLY, PayloadForm.FULL, [reason]) : fallback(r, reason);
}

function fallback(r: RouteRequest, reason: ReasonCode): RouteDecision {
    return laterInForeground(r)
        ? decision(Route.DEFER, PayloadForm.NONE, [reason, ReasonCode.DEFERRED_TO_FOREGROUND])
        : decision(Route.RULES, PayloadForm.NONE, [reason, ReasonCode.RULES_NO_MODEL]);
}

/** Gemini Nano runs only in the foreground; Gemma runs anywhere. */
function onDeviceUsable(r: RouteRequest): boolean {
    return (usable(r.device.nano) && r.device.foreground) || usable(r.device.gemma);
}

/** In the background, a model that will be able to run once the app is open again. */
function laterInForeground(r: RouteRequest): boolean {
    return (
        !r.device.foreground &&
        (usable(r.device.nano) ||
            r.device.nano === EngineAvailability.DOWNLOADING ||
            r.device.gemma === EngineAvailability.DOWNLOADING)
    );
}

function cloudUsable(r: RouteRequest): boolean {
    return (
        r.mode !== PrivacyMode.SEALED &&
        r.cloud.configured &&
        r.cloud.enabled &&
        r.cloud.budgetLeft > 0 &&
        r.device.online
    );
}

/** The input budget of the engine that would serve the request on the device. */
function onDeviceBudget(r: RouteRequest): number {
    const nanoServes =
        usable(r.device.nano) && r.device.foreground && (r.language.nanoValidated || !usable(r.device.gemma));
    return nanoServes ? r.nanoTokenBudget : r.gemmaTokenBudget;
}
