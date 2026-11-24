// `#gemma-parts` in a build that doesn't carry Gemma: the bridge reports `not-packaged`, and Chrome's built-in model is
// the only on-device engine.

import type { GemmaParts } from "./gemma-bridge.ts";

export function gemmaParts(): GemmaParts | null {
    return null;
}
