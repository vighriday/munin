import js from "@eslint/js";
import { defineConfig, globalIgnores } from "eslint/config";
import tseslint from "typescript-eslint";

export default defineConfig(
    globalIgnores([
        "apps/site/landing/",
        "**/dist/",
        "**/dist-cloud-stub/",
        "**/test-results/",
        "**/playwright-report/",
    ]),
    js.configs.recommended,
    tseslint.configs.strictTypeChecked,
    tseslint.configs.stylisticTypeChecked,
    {
        languageOptions: {
            parserOptions: {
                projectService: true,
                tsconfigRootDir: import.meta.dirname,
            },
        },
    },
    {
        // Configuration files sit outside any TypeScript project.
        files: ["**/*.js", "**/*.mjs", "**/vitest.config.ts", "**/vite.config.ts", "**/playwright.config.ts"],
        extends: [tseslint.configs.disableTypeChecked],
    },
    {
        files: ["**/*.tsx"],
        rules: {
            "@typescript-eslint/no-confusing-void-expression": ["error", { ignoreArrowShorthand: true }],
            "@typescript-eslint/no-misused-promises": ["error", { checksVoidReturn: { attributes: false } }],
        },
    },
    {
        // A test that indexes a value it just built may say so; a wrong assertion fails the test.
        files: ["**/test/**/*.ts", "**/e2e/**/*.ts"],
        rules: {
            "@typescript-eslint/no-non-null-assertion": "off",
        },
    },
);
