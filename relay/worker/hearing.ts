// Private speech inference. Only immutable, bundled weights are fetched.
// The request body and the transcript never leave this request in an asset fetch.
import { align } from "./alignment.mjs";
import { choose, join, phrases } from "./bilingual.mjs";
type Lang = "es" | "en" | "auto";
type SpeechModule = {
  memory: WebAssembly.Memory;
  _initialize: () => void;
  scores: () => number;
  pieces: () => number;
  count: () => number;
  frames: () => number;
  allocate: (size: number) => number;
  decode: (a: number, na: number, b: number, nb: number, pcm: number, count: number) => number;
};
const sha = async (bytes: ArrayBuffer) =>
  Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", bytes)), (v) =>
    v.toString(16).padStart(2, "0"),
  ).join("");
const files = {
  es: ["es.bin", 13983456, "7f8d5978852d772f48d5dd11428e2445581c9cfbd186d971ff543f33d63c71fb"],
  en: ["en.bin", 13982621, "452e332e21f46f161e383a1f26f36294785b2782cb3252928841dd7e6480c68b"],
  esWords: [
    "es-words.bin",
    1288852,
    "a26b228d3b9e10e8f08b38f7f713c3b9c5ad9701b23a49966a3c2fa80256b826",
  ],
  enWords: [
    "en-words.bin",
    1288852,
    "00f174f83ad70d865301304fd51897839c542d6f887f8e93e4e1b83938566a1f",
  ],
} as const;
async function asset(assets: Fetcher, origin: string, key: keyof typeof files) {
  const [file, length, expected] = files[key];
  const r = await assets.fetch(origin + "/oido/" + file, { redirect: "manual" });
  if (r.status !== 200) throw Error("asset");
  const b = await r.arrayBuffer();
  if (b.byteLength !== length || (await sha(b)) !== expected) throw Error("integrity");
  return new Uint8Array(b);
}
// The signed request handler has already validated the canonical RIFF, PCM and duration.
function pcm16(bytes: Uint8Array) {
  const v = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const rate = v.getUint32(24, true);
  if ((rate !== 8000 && rate !== 16000) || bytes.length % 2 !== 0) throw Error("format");
  const ratio = 16000 / rate;
  const n = (bytes.length - 44) / 2;
  if (n < rate * 0.4 || n > 20 * rate) throw Error("duration");
  const pcm = new Int16Array(n * ratio);
  let peak = 0;
  for (let i = 0; i < n; i++) {
    const s = v.getInt16(44 + 2 * i, true);
    if (Math.abs(s) > peak) peak = Math.abs(s);
    pcm[i * ratio] = s;
    if (ratio === 2) pcm[2 * i + 1] = (s + v.getInt16(44 + 2 * Math.min(i + 1, n - 1), true)) >> 1;
  }
  if (peak < 24) {
    pcm.fill(0);
    throw Error("silence");
  }
  return pcm;
}
export async function hear(
  assets: Fetcher,
  dsp: WebAssembly.Module,
  bytes: Uint8Array,
  language: Lang,
  origin = "https://assets.invalid",
): Promise<string> {
  if (!["es", "en", "auto"].includes(language)) throw Error("language");
  const pcm = pcm16(bytes);
  let instance: SpeechModule | undefined;
  try {
    // Only the copy used for recognition is segmented. The attached WAV is
    // the user's original recording, in full, with no edits or new metadata.
    const chunks = phrases(pcm);
    const m = (instance = new WebAssembly.Instance(dsp).exports as unknown as SpeechModule);
    m._initialize();
    const acoustic = m.allocate(14000000),
      tokens = m.allocate(1288852),
      sound = m.allocate(640000);
    if (!acoustic || !tokens || !sound) throw Error("allocation");
    async function run(lang: "es" | "en") {
      if (language !== "auto" && language !== lang) return chunks.map(() => null);
      const [a, b] = await Promise.all([
        asset(assets, origin, lang),
        asset(assets, origin, lang === "es" ? "esWords" : "enWords"),
      ]);
      new Uint8Array(m.memory.buffer, acoustic, a.length).set(a);
      new Uint8Array(m.memory.buffer, tokens, b.length).set(b);
      return chunks.map((chunk: Int16Array) => {
        const pad = Math.min(1600, Math.floor((320000 - chunk.length) / 2)),
          count = chunk.length + 2 * pad;
        const input = new Int16Array(m.memory.buffer, sound, count);
        input.fill(0);
        input.set(chunk, pad);
        if (!m.decode(acoustic, a.length, tokens, b.length, sound, count)) return null;
        return align(m);
      });
    }
    // Reuse the large buffers only within this one request. Neither acoustic
    // model nor native decoder state is shared across notes or owners.
    const es = await run("es"),
      en = await run("en");
    const picks = chunks.map((_, i) => choose(es[i], en[i]));
    const parts = join(
      picks.map((p, i) => (p.length ? p : chunks[i].length >= 16000 ? [{ lang: "?", text: "…" }] : [])),
    );
    const multi = parts.length > 1;
    if (!parts.some((p) => p.lang !== "?")) throw Error("unrecognized");
    const words = parts
      .map((p) => (multi ? "[" + p.lang + "] " : "") + p.text)
      .join(" ")
      .trim();
    if (!words || words.length > 1500) throw Error("unrecognized");
    return words;
  } finally {
    pcm.fill(0);
    if (instance) new Uint8Array(instance.memory.buffer).fill(0);
  }
}
