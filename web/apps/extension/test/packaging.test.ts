import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { inflateSync } from "node:zlib";
import { describe, expect, test } from "vitest";
import { buildManifest, CLOUD_HOSTS, extensionCsp, ICON_SIZES } from "../src/manifest.ts";
import { encodePng, parseIcon, parsePath, rasterize, renderIcon } from "../tools/icons.ts";
import { remoteCodeFindings } from "../tools/package.ts";
import { createZip } from "../tools/zip.ts";

const favicon = readFileSync(new URL("../../site/public/favicon.svg", import.meta.url), "utf8");
const sha = (data: Uint8Array): string => createHash("sha256").update(data).digest("hex");

describe("the manifest", () => {
    const manifest = buildManifest("1.2.3", false);

    test("is Manifest V3, with no way into a private window", () => {
        expect(manifest.manifest_version).toBe(3);
        expect(manifest.version).toBe("1.2.3");
        expect(manifest.incognito).toBe("not_allowed");
    });

    test("asks for the least it can", () => {
        expect(manifest.permissions).toEqual(["sidePanel", "storage", "scripting"]);
        expect(manifest).not.toHaveProperty("host_permissions");
        expect(manifest).not.toHaveProperty("content_scripts");
        expect(manifest).not.toHaveProperty("web_accessible_resources");
        expect(manifest).not.toHaveProperty("externally_connectable");
    });

    test("asks for each site's access only when its switch is turned on", () => {
        expect(manifest.optional_host_permissions).toEqual([
            "https://www.youtube.com/*",
            "https://www.instagram.com/*",
        ]);
    });

    test("has every icon size", () => {
        expect(Object.keys(manifest.icons as object)).toEqual(ICON_SIZES.map(String));
    });

    test("opens as a side panel", () => {
        expect(manifest.side_panel).toEqual({ default_path: "index.html" });
    });
});

describe("the content-security policy", () => {
    test("runs only the package's own code", () => {
        const csp = extensionCsp(true);
        expect(csp).toContain("script-src 'self';");
        expect(csp).toContain("object-src 'none'");
        expect(csp).not.toContain("unsafe-eval");
        expect(csp).not.toContain("unsafe-inline");
        expect(csp).not.toContain("recaptcha");
    });

    test("reaches no host at all in a build without a cloud", () => {
        const csp = extensionCsp(false);
        expect(csp).toContain("connect-src 'self';");
        expect(csp).not.toContain("https:");
    });

    test("reaches only Firebase in a build with one", () => {
        const connect = /connect-src ([^;]+)/u.exec(extensionCsp(true))?.[1] ?? "";
        expect(connect.split(" ")).toEqual(["'self'", ...CLOUD_HOSTS]);
    });
});

describe("the remote-code check", () => {
    test.each([
        "fetch('https://cdn.jsdelivr.net/npm/x/wasm/a.wasm')",
        "const u = `https://huggingface.co/model/resolve/main/a.bin`",
        '<script src="https://unpkg.com/preact"></script>',
        '<link rel="stylesheet" href="https://example.com/a.css" />',
        'import("https://esm.sh/preact")',
    ])("finds %s", (text) => {
        expect(remoteCodeFindings("a.js", text)).not.toEqual([]);
    });

    test.each([
        'case "huggingface.co": return "model-download";',
        '<script type="module" src="./assets/index.js"></script>',
        'import("./chunk.js")',
    ])("allows %s", (text) => {
        expect(remoteCodeFindings("a.js", text)).toEqual([]);
    });
});

describe("the zip", () => {
    const files = [
        { path: "manifest.json", data: Buffer.from("{}") },
        { path: "assets/a.js", data: Buffer.from("console.log(1)") },
        { path: "icons/icon-16.png", data: Buffer.from([1, 2, 3]) },
    ];

    test("has the same bytes however the files arrive", () => {
        expect(sha(createZip(files))).toBe(sha(createZip([...files].reverse())));
    });

    test("is a readable archive with sorted names", () => {
        const zip = Buffer.from(createZip(files));
        expect(zip.readUInt32LE(0)).toBe(0x04034b50);
        const end = zip.length - 22;
        expect(zip.readUInt32LE(end)).toBe(0x06054b50);
        expect(zip.readUInt16LE(end + 10)).toBe(3);
        const names: string[] = [];
        let at = zip.readUInt32LE(end + 16);
        for (let index = 0; index < 3; index++) {
            expect(zip.readUInt32LE(at)).toBe(0x02014b50);
            const nameLength = zip.readUInt16LE(at + 28);
            names.push(zip.toString("utf8", at + 46, at + 46 + nameLength));
            at += 46 + nameLength;
        }
        expect(names).toEqual(["assets/a.js", "icons/icon-16.png", "manifest.json"]);
    });

    test("stores the data as it is", () => {
        const zip = Buffer.from(createZip([{ path: "a.txt", data: Buffer.from("hello") }]));
        expect(zip.toString("utf8", 30 + "a.txt".length, 30 + "a.txt".length + 5)).toBe("hello");
    });

    test("refuses a path that isn't relative with forward slashes", () => {
        expect(() => createZip([{ path: "/abs.txt", data: Buffer.alloc(0) }])).toThrow();
        expect(() => createZip([{ path: "a\\b.txt", data: Buffer.alloc(0) }])).toThrow();
    });
});

describe("the icons", () => {
    function decode(png: Uint8Array): { width: number; height: number; pixels: Buffer } {
        const buffer = Buffer.from(png);
        expect(buffer.subarray(0, 8)).toEqual(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]));
        const width = buffer.readUInt32BE(16);
        const height = buffer.readUInt32BE(20);
        const parts: Buffer[] = [];
        for (let at = 8; at < buffer.length;) {
            const length = buffer.readUInt32BE(at);
            if (buffer.toString("latin1", at + 4, at + 8) === "IDAT") {
                parts.push(buffer.subarray(at + 8, at + 8 + length));
            }
            at += 12 + length;
        }
        const raw = inflateSync(Buffer.concat(parts));
        const stride = width * 4;
        const pixels = Buffer.alloc(stride * height);
        for (let row = 0; row < height; row++) {
            expect(raw[row * (stride + 1)]).toBe(0);
            raw.copy(pixels, row * stride, row * (stride + 1) + 1, (row + 1) * (stride + 1));
        }
        return { width, height, pixels };
    }

    const pixel = (image: { width: number; pixels: Buffer }, x: number, y: number): number[] => {
        const at = (y * image.width + x) * 4;
        return [...image.pixels.subarray(at, at + 4)];
    };

    test.each(ICON_SIZES)("draws the raven at %ipx", (size) => {
        const image = decode(renderIcon(favicon, size));
        expect(image.width).toBe(size);
        expect(image.height).toBe(size);
    });

    test("is transparent outside the rounded square, and brand blue inside it", () => {
        const image = decode(renderIcon(favicon, 128));
        expect(pixel(image, 0, 0)[3]).toBe(0);
        expect(pixel(image, 12, 64)).toEqual([0x3b, 0x5b, 0xdb, 255]);
    });

    test("has a white raven on it", () => {
        const image = decode(renderIcon(favicon, 128));
        let white = 0;
        for (let at = 0; at < image.pixels.length; at += 4) {
            if (image.pixels[at] === 255 && image.pixels[at + 1] === 255 && image.pixels[at + 2] === 255) white++;
        }
        expect(white / (128 * 128)).toBeGreaterThan(0.05);
        expect(white / (128 * 128)).toBeLessThan(0.5);
    });

    test("leaves the eye open, which is what the even-odd rule is for", () => {
        const icon = parseIcon(favicon);
        const eye = rasterize({ ...icon, shapes: icon.shapes }, 128);
        const scale = 128 / icon.viewBox;
        const x = Math.round((64.5 * 0.54 - 2) * scale);
        const y = Math.round((35.5 * 0.54 - 5) * scale);
        const at = (y * 128 + x) * 4;
        expect(eye[at]).toBe(0x3b);
    });

    test("comes out the same every time", () => {
        expect(sha(renderIcon(favicon, 48))).toBe(sha(renderIcon(favicon, 48)));
    });

    test("refuses an SVG it doesn't understand, rather than drawing the wrong thing", () => {
        expect(() => parseIcon("<svg></svg>")).toThrow();
        expect(() => parsePath("M0,0 Q1,1 2,2")).toThrow();
        expect(() => parsePath("M0,0 a1,2 0 1,0 3,0")).toThrow();
    });

    test("a large image spans several stored blocks", () => {
        const size = 300;
        const decoded = decode(encodePng(new Uint8Array(size * size * 4).fill(200), size));
        expect(decoded.pixels.every((byte) => byte === 200)).toBe(true);
    });
});
