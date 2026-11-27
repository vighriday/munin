// The SIL Open Font License asks that each copy of a font travel with its copyright notice and license. The site and
// the extension both ship Fontsource builds of Munin's typefaces, so both builds copy each family's license beside them.

import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import type { Plugin } from "vite";

/** The font packages the UI imports, by the file name their license gets in the build. */
export const FONT_PACKAGES: Readonly<Record<string, string>> = {
    "jetbrains-mono": "@fontsource-variable/jetbrains-mono",
    newsreader: "@fontsource-variable/newsreader",
    "noto-serif-devanagari": "@fontsource-variable/noto-serif-devanagari",
    "plus-jakarta-sans": "@fontsource-variable/plus-jakarta-sans",
};

/** Emits `licenses/<family>.txt` for every font package, read from the installed package. */
export function fontLicenses(from: string): Plugin {
    const require = createRequire(from);
    return {
        name: "munin-font-licenses",
        apply: "build",
        generateBundle() {
            for (const [family, pkg] of Object.entries(FONT_PACKAGES)) {
                this.emitFile({
                    type: "asset",
                    fileName: `licenses/${family}.txt`,
                    source: readFileSync(require.resolve(`${pkg}/LICENSE`), "utf8"),
                });
            }
        },
    };
}
