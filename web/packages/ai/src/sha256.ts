/* eslint-disable @typescript-eslint/no-non-null-assertion -- every index below is inside a fixed-size block. */

// An incremental SHA-256. WebCrypto's digest needs the whole input in one buffer, which a 2.3 GB model cannot be, so
// the download hashes itself as it streams.

// prettier-ignore
const K = new Uint32Array([
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);

const BLOCK_BYTES = 64;

export class Sha256 {
    private readonly state = new Uint32Array([
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ]);
    private readonly words = new Uint32Array(64);
    private readonly pending = new Uint8Array(BLOCK_BYTES);
    private pendingBytes = 0;
    private totalBytes = 0;

    /** Adds `data` to the hash. */
    update(data: Uint8Array): void {
        this.totalBytes += data.length;
        let offset = 0;
        if (this.pendingBytes > 0) {
            const take = Math.min(BLOCK_BYTES - this.pendingBytes, data.length);
            this.pending.set(data.subarray(0, take), this.pendingBytes);
            this.pendingBytes += take;
            offset = take;
            if (this.pendingBytes < BLOCK_BYTES) return;
            this.compress(this.pending, 0);
            this.pendingBytes = 0;
        }
        while (data.length - offset >= BLOCK_BYTES) {
            this.compress(data, offset);
            offset += BLOCK_BYTES;
        }
        if (offset < data.length) {
            this.pending.set(data.subarray(offset));
            this.pendingBytes = data.length - offset;
        }
    }

    /** Finishes the hash and returns it as lowercase hex. The instance can't be used afterwards. */
    digestHex(): string {
        const bits = this.totalBytes * 8;
        const padded = new Uint8Array(this.pendingBytes < 56 ? BLOCK_BYTES : BLOCK_BYTES * 2);
        padded.set(this.pending.subarray(0, this.pendingBytes));
        padded[this.pendingBytes] = 0x80;
        const view = new DataView(padded.buffer);
        view.setUint32(padded.length - 8, Math.floor(bits / 0x1_0000_0000));
        view.setUint32(padded.length - 4, bits >>> 0);
        for (let offset = 0; offset < padded.length; offset += BLOCK_BYTES) this.compress(padded, offset);
        return Array.from(this.state, (word) => word.toString(16).padStart(8, "0")).join("");
    }

    private compress(block: Uint8Array, start: number): void {
        const w = this.words;
        for (let i = 0; i < 16; i++) {
            const at = start + i * 4;
            w[i] = (block[at]! << 24) | (block[at + 1]! << 16) | (block[at + 2]! << 8) | block[at + 3]!;
        }
        for (let i = 16; i < 64; i++) {
            const w15 = w[i - 15]!;
            const w2 = w[i - 2]!;
            const s0 = ((w15 >>> 7) | (w15 << 25)) ^ ((w15 >>> 18) | (w15 << 14)) ^ (w15 >>> 3);
            const s1 = ((w2 >>> 17) | (w2 << 15)) ^ ((w2 >>> 19) | (w2 << 13)) ^ (w2 >>> 10);
            w[i] = (w[i - 16]! + s0 + w[i - 7]! + s1) | 0;
        }
        const h = this.state;
        let a = h[0]!;
        let b = h[1]!;
        let c = h[2]!;
        let d = h[3]!;
        let e = h[4]!;
        let f = h[5]!;
        let g = h[6]!;
        let hh = h[7]!;
        for (let i = 0; i < 64; i++) {
            const s1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7));
            const ch = (e & f) ^ (~e & g);
            const t1 = (hh + s1 + ch + K[i]! + w[i]!) | 0;
            const s0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10));
            const maj = (a & b) ^ (a & c) ^ (b & c);
            const t2 = (s0 + maj) | 0;
            hh = g;
            g = f;
            f = e;
            e = (d + t1) | 0;
            d = c;
            c = b;
            b = a;
            a = (t1 + t2) | 0;
        }
        h[0] = (h[0]! + a) | 0;
        h[1] = (h[1]! + b) | 0;
        h[2] = (h[2]! + c) | 0;
        h[3] = (h[3]! + d) | 0;
        h[4] = (h[4]! + e) | 0;
        h[5] = (h[5]! + f) | 0;
        h[6] = (h[6]! + g) | 0;
        h[7] = (h[7]! + hh) | 0;
    }
}

/** The SHA-256 of a text's UTF-8 bytes, as lowercase hex. */
export function sha256Text(text: string): string {
    const hash = new Sha256();
    hash.update(new TextEncoder().encode(text));
    return hash.digestHex();
}
