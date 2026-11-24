// Turns the build output into a loadable extension: its manifest and icons, a check that nothing in it reaches a remote
// host for code, and the zip.

import { mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, relative, sep } from "node:path";
import { createZip, type ZipEntry } from "./zip.ts";
import { renderIcon } from "./icons.ts";

export function listFiles(root: string): string[] {
    return readdirSync(root).flatMap((name) => {
        const path = join(root, name);
        return statSync(path).isDirectory() ? listFiles(path) : [path];
    });
}

// Where the web app fetches its Gemma runtime and model, and the usual script CDNs. No address on them may appear in the
// package. A bare host name is allowed: the egress guard needs those to label and refuse a request.
const REMOTE_CODE_ORIGINS = [
    "https://cdn.jsdelivr.net",
    "https://huggingface.co",
    "https://hf.co",
    "https://unpkg.com",
    "https://cdnjs.cloudflare.com",
    "https://esm.sh",
    "https://esm.run",
    "https://cdn.skypack.dev",
];
const REMOTE_SCRIPT_TAG = /<script[^>]+src=["']?https?:/iu;
const REMOTE_IMPORT = /\bimport\s*\(\s*["'`]https?:/iu;
const REMOTE_STYLESHEET = /<link[^>]+href=["']?https?:/iu;

/** Every reference to remotely hosted code in a text file, for the build to refuse. */
export function remoteCodeFindings(file: string, text: string): string[] {
    const findings = REMOTE_CODE_ORIGINS.filter((origin) => text.includes(origin)).map(
        (origin) => `${file}: ${origin}`,
    );
    if (REMOTE_SCRIPT_TAG.test(text)) findings.push(`${file}: a remote script tag`);
    if (REMOTE_IMPORT.test(text)) findings.push(`${file}: a remote import`);
    if (REMOTE_STYLESHEET.test(text)) findings.push(`${file}: a remote stylesheet`);
    return findings;
}

export function writeIcons(outDir: string, svg: string, sizes: readonly number[]): void {
    const dir = join(outDir, "icons");
    mkdirSync(dir, { recursive: true });
    for (const size of sizes) writeFileSync(join(dir, `icon-${String(size)}.png`), renderIcon(svg, size));
}

/** Fails the build if anything in the package refers to remotely hosted code. */
export function assertNoRemoteCode(outDir: string): void {
    const findings = listFiles(outDir)
        .filter((file) => /\.(?:js|html|css|json)$/u.test(file))
        .flatMap((file) => remoteCodeFindings(relative(outDir, file), readFileSync(file, "utf8")));
    if (findings.length > 0) throw new Error(`the package refers to remote code:\n${findings.join("\n")}`);
}

/** Zips a directory into one reproducible archive. */
export function writeZip(outDir: string, zipPath: string): void {
    const entries: ZipEntry[] = listFiles(outDir).map((file) => ({
        path: relative(outDir, file).split(sep).join("/"),
        data: readFileSync(file),
    }));
    mkdirSync(dirname(zipPath), { recursive: true });
    writeFileSync(zipPath, createZip(entries));
}
