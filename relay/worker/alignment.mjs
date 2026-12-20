/**
 * Recover the highest-scoring CTC path for the decoder output. Emission
 * times align the Spanish and English readings of the very same audio.
 * Keep scores and frame data local to inference, never in the receipt.
 */
export function align(m) {
  const frames = m.frames(),
    n = m.count(),
    blank = 1024,
    dim = blank + 1;
  if (
    !Number.isInteger(n) ||
    !Number.isInteger(frames) ||
    frames < 1 ||
    frames > 502 ||
    n < 1 ||
    n > frames
  )
    return null;
  const mem = m.memory.buffer;
  const x = new Float32Array(mem, m.scores(), frames * dim);
  const ids = new Int32Array(mem, m.pieces(), 3 * n);
  const pieces = [],
    dec = new TextDecoder("utf-8", { fatal: true });
  for (let i = 0; i < n; i++) {
    const id = ids[3 * i],
      start = ids[3 * i + 1],
      size = ids[3 * i + 2];
    if (id < 0 || id >= blank || start < 1 || size < 1 || size > 255) return null;
    const text = dec.decode(new Uint8Array(mem, start, size));
    pieces.push({ id, text, at: 0, loss: Infinity });
  }
  const states = n * 2 + 1,
    emission = new Uint16Array(states).fill(blank);
  for (let i = 0; i < n; i++) emission[2 * i + 1] = pieces[i].id;
  const prev = new Uint8Array(states * frames);
  let a = new Float64Array(states).fill(-Infinity),
    b = new Float64Array(states);
  a[0] = 0;
  for (let t = 0; t < frames; t++) {
    const p = t * dim;
    let hi = -Infinity;
    for (let k = p; k < p + dim; k++) if (x[k] > hi) hi = x[k];
    let z = 0;
    for (let k = p; k < p + dim; k++) if (x[k] > hi - 20) z += Math.exp(x[k] - hi);
    const norm = hi + Math.log(z);
    for (let k = p; k < p + dim; k++) x[k] -= norm;
    for (let i = 0; i < states; i++) {
      let parent = i;
      if (i && a[i - 1] > a[parent]) parent = i - 1;
      if (i >= 3 && i & 1 && emission[i] !== emission[i - 2] && a[i - 2] > a[parent]) parent = i - 2;
      prev[t * states + i] = i - parent;
      b[i] = a[parent] + x[p + emission[i]];
    }
    const sw = a;
    a = b;
    b = sw;
  }
  let j = states - 1;
  if (a[j - 1] > a[j]) j--;
  if (!Number.isFinite(a[j])) return null;
  const cost = new Float32Array(frames);
  for (let t = frames - 1; t >= 0; t--) {
    const v = -x[t * dim + emission[j]];
    cost[t] = v;
    if (j & 1) {
      const token = pieces[j >> 1];
      if (v < token.loss) {
        token.loss = v;
        token.at = t;
      }
    }
    j -= prev[t * states + j];
  }
  const words = [];
  for (const p of pieces) {
    if (!Number.isFinite(p.loss)) return null;
    if (!words.length || p.text.startsWith(" "))
      words.push({ word: "", at: p.at, end: p.at, n: 0, loss: 0 });
    const w = words[words.length - 1];
    w.word += p.text.trimStart();
    w.end = p.at;
    w.loss += p.loss;
    w.n++;
  }
  return { frames, cost, pieces, words: words.filter((w) => w.word) };
}
