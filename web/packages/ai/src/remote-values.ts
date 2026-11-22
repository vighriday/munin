// The AI settings Remote Config can change without a release, with the Android app's keys and defaults.

export interface AiRemoteValues {
    readonly cloudModel: string;
    readonly chatModel: string;
    readonly cloudEnabled: boolean;
    readonly nanoEnabled: boolean;
    readonly dailyBudget: number;
    readonly nanoInputTokenBudget: number;
    readonly gemmaInputTokenBudget: number;
    readonly promptSet: number;
}

export const REMOTE_KEYS = Object.freeze({
    cloudModel: "ai_cloud_model",
    chatModel: "ai_chat_model",
    cloudEnabled: "ai_cloud_enabled",
    nanoEnabled: "ai_nano_enabled",
    dailyBudget: "ai_cloud_daily_budget",
    nanoInputTokenBudget: "ai_nano_input_token_budget",
    gemmaInputTokenBudget: "ai_gemma_input_token_budget",
    promptSet: "ai_prompt_set",
} as const);

export const DEFAULT_REMOTE_VALUES: AiRemoteValues = Object.freeze({
    cloudModel: "gemini-3.5-flash-lite",
    chatModel: "gemini-4-hydrogen",
    cloudEnabled: true,
    nanoEnabled: true,
    dailyBudget: 300,
    nanoInputTokenBudget: 3000,
    gemmaInputTokenBudget: 3500,
    promptSet: 1,
});

/** `values` with every malformed one (a blank model name, a negative budget) replaced by its default. */
export function sanitizeRemoteValues(values: AiRemoteValues): AiRemoteValues {
    const d = DEFAULT_REMOTE_VALUES;
    const whole = (value: number, min: number, fallback: number): number =>
        Number.isInteger(value) && value >= min ? value : fallback;
    return {
        cloudModel: values.cloudModel.trim() === "" ? d.cloudModel : values.cloudModel,
        chatModel: values.chatModel.trim() === "" ? d.chatModel : values.chatModel,
        cloudEnabled: values.cloudEnabled,
        nanoEnabled: values.nanoEnabled,
        dailyBudget: whole(values.dailyBudget, 0, d.dailyBudget),
        nanoInputTokenBudget: whole(values.nanoInputTokenBudget, 1, d.nanoInputTokenBudget),
        gemmaInputTokenBudget: whole(values.gemmaInputTokenBudget, 1, d.gemmaInputTokenBudget),
        promptSet: whole(values.promptSet, 1, d.promptSet),
    };
}

/** The defaults as Remote Config's default map, keyed by parameter name. */
export function toConfigDefaults(values: AiRemoteValues): Record<string, string | number | boolean> {
    return {
        [REMOTE_KEYS.cloudModel]: values.cloudModel,
        [REMOTE_KEYS.chatModel]: values.chatModel,
        [REMOTE_KEYS.cloudEnabled]: values.cloudEnabled,
        [REMOTE_KEYS.nanoEnabled]: values.nanoEnabled,
        [REMOTE_KEYS.dailyBudget]: values.dailyBudget,
        [REMOTE_KEYS.nanoInputTokenBudget]: values.nanoInputTokenBudget,
        [REMOTE_KEYS.gemmaInputTokenBudget]: values.gemmaInputTokenBudget,
        [REMOTE_KEYS.promptSet]: values.promptSet,
    };
}
