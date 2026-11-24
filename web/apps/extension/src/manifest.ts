// The extension's manifest, built at compile time so the content-security policy lists the cloud only in a build that
// has one. Nothing else is reachable: every script, style and font ships inside the package.

import { PLATFORM_ORIGIN, PLATFORMS } from "./capture/address.ts";

/** The hosts Firebase AI Logic, App Check and Remote Config answer on. */
export const CLOUD_HOSTS: readonly string[] = [
    "https://firebasevertexai.googleapis.com",
    "https://firebaseinstallations.googleapis.com",
    "https://firebaseremoteconfig.googleapis.com",
    "https://content-firebaseappcheck.googleapis.com",
];

export const ICON_SIZES = [16, 32, 48, 128] as const;

/** The policy for the extension's own pages. */
export function extensionCsp(cloud: boolean): string {
    const connect = cloud ? `'self' ${CLOUD_HOSTS.join(" ")}` : "'self'";
    return [
        "default-src 'none'",
        "script-src 'self'",
        "style-src 'self'",
        "font-src 'self'",
        "img-src 'self' data:",
        `connect-src ${connect}`,
        "object-src 'none'",
        "base-uri 'none'",
        "form-action 'none'",
    ].join("; ");
}

export function buildManifest(version: string, cloud: boolean): Readonly<Record<string, unknown>> {
    const icons = Object.fromEntries(ICON_SIZES.map((size) => [String(size), `icons/icon-${String(size)}.png`]));
    return {
        manifest_version: 3,
        name: "Munin",
        version,
        description: "A private memory for the Shorts and Reels you watch. It stays in your browser unless you say so.",
        // The first release with the built-in model in extensions, which is the on-device engine here.
        minimum_chrome_version: "138",
        incognito: "not_allowed",
        icons,
        action: { default_title: "Open Munin", default_icon: icons },
        side_panel: { default_path: "index.html" },
        background: { service_worker: "background.js" },
        permissions: ["sidePanel", "storage", "scripting"],
        // Asked for one site at a time, when the person turns its switch on, and given back when they turn it off.
        optional_host_permissions: PLATFORMS.map((platform) => PLATFORM_ORIGIN[platform]),
        content_security_policy: { extension_pages: extensionCsp(cloud) },
    };
}
