// The Gemma bridge's errors, apart from the code that downloads and runs the model so that a build without Gemma can
// still name them.

/** The engine could not be loaded at all, as opposed to one answer failing. */
export class GemmaLoadError extends Error {
    override readonly name = "GemmaLoadError";
}

/** The download could not finish; `kind` says what the user can do about it. */
export class GemmaStoreError extends Error {
    override readonly name = "GemmaStoreError";
    readonly kind: "storage" | "network" | "integrity";

    constructor(kind: "storage" | "network" | "integrity", message: string) {
        super(message);
        this.kind = kind;
    }
}
