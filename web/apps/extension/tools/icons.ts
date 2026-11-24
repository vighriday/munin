// Draws Munin's raven from the site's favicon at each icon size. The SVG is simple (one rounded square and one even-odd
// path), so a small rasterizer does it with no native dependency and the same bytes on every machine. Anything in the
// file it doesn't understand is an error rather than a wrong icon.

import { crc32 } from "node:zlib";

type Point = readonly [number, number];
type Polygon = readonly Point[];

interface Icon {
    readonly viewBox: number;
    readonly background: readonly [number, number, number];
    readonly radius: number;
    readonly foreground: readonly [number, number, number];
    readonly shapes: readonly Polygon[];
}

const CURVE_STEPS = 24;
// Samples per pixel along each axis.
const SUPERSAMPLE = 8;

function hexColor(value: string): readonly [number, number, number] {
    const match = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/iu.exec(value);
    if (match === null) throw new Error(`unsupported colour: ${value}`);
    return [parseInt(match[1] ?? "", 16), parseInt(match[2] ?? "", 16), parseInt(match[3] ?? "", 16)];
}

function attribute(tag: string, name: string): string {
    const value = new RegExp(`\\s${name}="([^"]*)"`, "u").exec(tag)?.[1];
    if (value === undefined) throw new Error(`the icon has no ${name} on: ${tag}`);
    return value;
}

function arcPoints(from: Point, rx: number, ry: number, large: boolean, sweep: boolean, to: Point): Point[] {
    if (rx !== ry) throw new Error("the icon has an elliptical arc");
    const [x1, y1] = from;
    const [x2, y2] = to;
    const dx = (x1 - x2) / 2;
    const dy = (y1 - y2) / 2;
    const radius = Math.max(rx, Math.hypot(dx, dy));
    const factor =
        (large === sweep ? -1 : 1) *
        Math.sqrt(Math.max(0, (radius * radius - dx * dx - dy * dy) / (dx * dx + dy * dy)));
    const cx = factor * dy + (x1 + x2) / 2;
    const cy = -factor * dx + (y1 + y2) / 2;
    const start = Math.atan2(y1 - cy, x1 - cx);
    let delta = Math.atan2(y2 - cy, x2 - cx) - start;
    if (sweep && delta < 0) delta += 2 * Math.PI;
    if (!sweep && delta > 0) delta -= 2 * Math.PI;
    const points: Point[] = [];
    for (let step = 1; step <= CURVE_STEPS; step++) {
        const angle = start + (delta * step) / CURVE_STEPS;
        points.push([cx + radius * Math.cos(angle), cy + radius * Math.sin(angle)]);
    }
    return points;
}

function cubicPoints(from: Point, c1: Point, c2: Point, to: Point): Point[] {
    const points: Point[] = [];
    for (let step = 1; step <= CURVE_STEPS; step++) {
        const t = step / CURVE_STEPS;
        const u = 1 - t;
        points.push([
            u * u * u * from[0] + 3 * u * u * t * c1[0] + 3 * u * t * t * c2[0] + t * t * t * to[0],
            u * u * u * from[1] + 3 * u * u * t * c1[1] + 3 * u * t * t * c2[1] + t * t * t * to[1],
        ]);
    }
    return points;
}

/** Flattens the path commands the favicon uses into polygons. */
export function parsePath(d: string): Polygon[] {
    const tokens = d.match(/[a-zA-Z]|-?(?:\d+\.\d*|\.\d+|\d+)/gu) ?? [];
    let index = 0;
    const number = (): number => {
        const token = tokens[index++];
        if (token === undefined || Number.isNaN(Number(token))) throw new Error("the icon's path is malformed");
        return Number(token);
    };
    const polygons: Point[][] = [];
    let current: Point[] = [];
    let at: Point = [0, 0];
    while (index < tokens.length) {
        const command = tokens[index++];
        switch (command) {
            case "M":
                at = [number(), number()];
                current = [at];
                polygons.push(current);
                break;
            case "L":
                at = [number(), number()];
                current.push(at);
                break;
            case "h":
                at = [at[0] + number(), at[1]];
                current.push(at);
                break;
            case "v":
                at = [at[0], at[1] + number()];
                current.push(at);
                break;
            case "C": {
                const c1: Point = [number(), number()];
                const c2: Point = [number(), number()];
                const to: Point = [number(), number()];
                current.push(...cubicPoints(at, c1, c2, to));
                at = to;
                break;
            }
            case "a": {
                const rx = number();
                const ry = number();
                number(); // The rotation means nothing on a circle.
                const large = number() === 1;
                const sweep = number() === 1;
                const to: Point = [at[0] + number(), at[1] + number()];
                current.push(...arcPoints(at, rx, ry, large, sweep, to));
                at = to;
                break;
            }
            case "Z":
                break;
            default:
                throw new Error(`the icon's path uses an unsupported command: ${String(command)}`);
        }
    }
    return polygons;
}

/** Reads the favicon: its rounded square, and its path under the group's translate and scale. */
export function parseIcon(svg: string): Icon {
    const viewBox = /viewBox="0 0 (\d+(?:\.\d+)?) \1"/u.exec(svg)?.[1];
    if (viewBox === undefined) throw new Error("the icon must have a square viewBox from the origin");
    const rect = /<rect\b[^>]*>/u.exec(svg)?.[0];
    const group = /<g\b[^>]*>/u.exec(svg)?.[0];
    const path = /<path\b[^>]*>/u.exec(svg)?.[0];
    if (rect === undefined || group === undefined || path === undefined) {
        throw new Error("the icon must be one rect and one path in a group");
    }
    if (attribute(path, "fill-rule") !== "evenodd") throw new Error("the icon's path must be even-odd");
    const transform = /^translate\((-?[\d.]+) (-?[\d.]+)\) scale\(([\d.]+)\)$/u.exec(attribute(group, "transform"));
    if (transform === null) throw new Error("the icon's group must translate and then scale");
    const [tx, ty, scale] = [Number(transform[1]), Number(transform[2]), Number(transform[3])];
    return {
        viewBox: Number(viewBox),
        background: hexColor(attribute(rect, "fill")),
        radius: Number(attribute(rect, "rx")),
        foreground: hexColor(attribute(path, "fill")),
        shapes: parsePath(attribute(path, "d")).map((polygon) =>
            polygon.map(([x, y]): Point => [x * scale + tx, y * scale + ty]),
        ),
    };
}

function insideRoundedSquare(x: number, y: number, size: number, radius: number): boolean {
    if (x < 0 || y < 0 || x > size || y > size) return false;
    const cx = Math.min(Math.max(x, radius), size - radius);
    const cy = Math.min(Math.max(y, radius), size - radius);
    return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius;
}

function insideEvenOdd(x: number, y: number, shapes: readonly Polygon[]): boolean {
    let inside = false;
    for (const polygon of shapes) {
        for (let i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
            const a = polygon[i];
            const b = polygon[j];
            if (a === undefined || b === undefined) continue;
            if (a[1] > y !== b[1] > y && x < ((b[0] - a[0]) * (y - a[1])) / (b[1] - a[1]) + a[0]) inside = !inside;
        }
    }
    return inside;
}

/** Straight RGBA pixels, top row first. */
export function rasterize(icon: Icon, size: number): Uint8Array {
    const pixels = new Uint8Array(size * size * 4);
    const unit = icon.viewBox / size;
    const samples = SUPERSAMPLE * SUPERSAMPLE;
    for (let row = 0; row < size; row++) {
        for (let column = 0; column < size; column++) {
            let covered = 0;
            let raven = 0;
            for (let sy = 0; sy < SUPERSAMPLE; sy++) {
                for (let sx = 0; sx < SUPERSAMPLE; sx++) {
                    const x = (column + (sx + 0.5) / SUPERSAMPLE) * unit;
                    const y = (row + (sy + 0.5) / SUPERSAMPLE) * unit;
                    if (!insideRoundedSquare(x, y, icon.viewBox, icon.radius)) continue;
                    covered++;
                    if (insideEvenOdd(x, y, icon.shapes)) raven++;
                }
            }
            const offset = (row * size + column) * 4;
            if (covered === 0) continue;
            const share = raven / covered;
            for (let channel = 0; channel < 3; channel++) {
                const back = icon.background[channel] ?? 0;
                const front = icon.foreground[channel] ?? 0;
                pixels[offset + channel] = Math.round(back + (front - back) * share);
            }
            pixels[offset + 3] = Math.round((covered / samples) * 255);
        }
    }
    return pixels;
}

function chunk(type: string, data: Uint8Array): Buffer {
    const head = Buffer.alloc(8);
    head.writeUInt32BE(data.length, 0);
    head.write(type, 4, "latin1");
    const body = Buffer.concat([head.subarray(4), data]);
    const tail = Buffer.alloc(4);
    tail.writeUInt32BE(crc32(body), 0);
    return Buffer.concat([head.subarray(0, 4), body, tail]);
}

function adler32(data: Uint8Array): number {
    let a = 1;
    let b = 0;
    for (const byte of data) {
        a = (a + byte) % 65521;
        b = (b + a) % 65521;
    }
    return ((b << 16) | a) >>> 0;
}

// Stored deflate blocks: no compressor involved, so a zlib update can't change the package's bytes.
function storedZlib(data: Uint8Array): Buffer {
    const MAX_BLOCK = 65_535;
    const parts: Buffer[] = [Buffer.from([0x78, 0x01])];
    for (let start = 0; start < data.length || start === 0; start += MAX_BLOCK) {
        const block = data.subarray(start, start + MAX_BLOCK);
        const last = start + MAX_BLOCK >= data.length;
        const header = Buffer.alloc(5);
        header.writeUInt8(last ? 1 : 0, 0);
        header.writeUInt16LE(block.length, 1);
        header.writeUInt16LE(~block.length & 0xffff, 3);
        parts.push(header, Buffer.from(block));
    }
    const check = Buffer.alloc(4);
    check.writeUInt32BE(adler32(data), 0);
    parts.push(check);
    return Buffer.concat(parts);
}

/** Encodes RGBA pixels as a PNG. */
export function encodePng(pixels: Uint8Array, size: number): Uint8Array {
    const header = Buffer.alloc(13);
    header.writeUInt32BE(size, 0);
    header.writeUInt32BE(size, 4);
    header.writeUInt8(8, 8); // Eight bits per channel.
    header.writeUInt8(6, 9); // RGBA.
    const stride = size * 4;
    const raw = new Uint8Array((stride + 1) * size);
    for (let row = 0; row < size; row++) {
        raw.set(pixels.subarray(row * stride, (row + 1) * stride), row * (stride + 1) + 1);
    }
    return Buffer.concat([
        Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
        chunk("IHDR", header),
        chunk("IDAT", storedZlib(raw)),
        chunk("IEND", new Uint8Array(0)),
    ]);
}

/** The favicon as a PNG of the given size. */
export function renderIcon(svg: string, size: number): Uint8Array {
    return encodePng(rasterize(parseIcon(svg), size), size);
}
