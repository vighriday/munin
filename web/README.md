# Munin on the web

An npm workspace for Munin's web platform. It needs Node 22.13 or a later LTS release, and npm 10 or later.

| Package                             | What it is                                                                                                                                |
| ----------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| [`@munin/router`](packages/router/) | The privacy router, ported from the Android app's `core-routing` module: it decides where each AI request runs, by whose data it carries. |

## Commands

Run them from `web/`:

```sh
npm ci                # install the exact versions in package-lock.json
npm run lint          # ESLint, with type-aware rules
npm run typecheck     # TypeScript in strict mode
npm test              # Vitest
npm run format:check  # Prettier; `npm run format` fixes what it reports
```

CI runs the same checks on every pull request and every push to `main`. Formatting follows the repository's `.editorconfig`.

## One policy on both platforms

`@munin/router` must make exactly the decisions the Kotlin router makes. Both test suites run every case in [`shared/routing-vectors.json`](../shared/routing-vectors.json), so a change to the policy goes into both routers and that file together, or one of the suites fails.

The port follows Kotlin down to the details that decide edge cases: text is read one UTF-16 code unit at a time, lower-casing ignores the locale, and integer arithmetic wraps at 32 bits, as Kotlin's `Int` does.
