import { defineConfig, devices } from "@playwright/test";

// Two builds of the same site: one with no Firebase project, one with an invented project whose cloud is stubbed.
const PLAIN = 4191;
const STUBBED = 4192;

export default defineConfig({
    testDir: "e2e",
    fullyParallel: false,
    workers: 1,
    forbidOnly: process.env["CI"] !== undefined,
    retries: process.env["CI"] === undefined ? 0 : 1,
    reporter: process.env["CI"] === undefined ? "list" : [["list"], ["github"]],
    timeout: 60_000,
    expect: { timeout: 15_000 },
    use: { ...devices["Desktop Chrome"], trace: "retain-on-failure", serviceWorkers: "block" },
    projects: [
        {
            name: "no-cloud",
            testMatch: /no-cloud\.spec\.ts/,
            use: { baseURL: `http://localhost:${String(PLAIN)}/app/` },
        },
        {
            name: "stubbed-cloud",
            testMatch: /stubbed-cloud\.spec\.ts/,
            use: { baseURL: `http://localhost:${String(STUBBED)}/app/` },
        },
    ],
    webServer: [
        {
            command: `npx vite preview --port ${String(PLAIN)} --strictPort`,
            port: PLAIN,
            reuseExistingServer: false,
        },
        {
            command: `npx vite preview --port ${String(STUBBED)} --strictPort --outDir dist-cloud-stub`,
            port: STUBBED,
            reuseExistingServer: false,
        },
    ],
});
