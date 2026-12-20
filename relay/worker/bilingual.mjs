// Split at pauses, with a floor that follows the background of this note.
// All offsets are in 16 kHz samples. Keep context on both sides of every cut.
export function phrases(pcm) {
  const hop = 320,
    n = Math.ceil(pcm.length / hop),
    levels = [];
  for (let i = 0; i < n; i++) {
    let q = 0,
      stop = Math.min((i + 1) * hop, pcm.length);
    for (let j = i * hop; j < stop; j++) q += pcm[j] * pcm[j];
    levels.push(Math.sqrt(q / (stop - i * hop)));
  }
  const sorted = levels.slice().sort((a, b) => a - b);
  const top = sorted[Math.floor(n * 0.96)],
    base = sorted[Math.floor(n * 0.075)];
  const local = levels.map((v, i) => Math.max(...levels.slice(Math.max(0, i - 18), i + 19)));
  const gate = (i) => Math.max(3, Math.min(local[i] * 0.068, Math.max(local[i] * 0.019, base * 2.1)));
  const pauses = [];
  let at = 0,
    voice = 0;
  while (at < n) {
    if (levels[at] > gate(at)) {
      voice++;
      at++;
      continue;
    }
    let l = at,
      best = 0,
      length = 0;
    while (at < n && levels[at] <= gate(at)) {
      length = levels[at] <= 4 ? length + 1 : 0;
      best = Math.max(best, length);
      at++;
    }
    if ((best >= 7 || at - l >= 19) && l >= 24 && n - at >= 22 && voice >= 15) {
      pauses.push({ frame: Math.floor((l + at) / 2), gap: at - l, left: l, right: at });
      voice = 0;
    }
  }
  // Rebalance only unusually quiet passages. The attachment is unchanged.
  const target = Math.min(2400, top * 0.45);
  let prev = 1;
  for (let i = 0; i < n; i++) {
    const gain = local[i] < 14 ? 1 : Math.min(50, Math.max(1, target / local[i]));
    const end = Math.min(pcm.length, (i + 1) * hop);
    for (let j = i * hop; j < end; j++) {
      const x = pcm[j] * (prev + ((gain - prev) * (j - i * hop)) / hop);
      pcm[j] = Math.min(32767, Math.max(-32768, x));
    }
    prev = gain;
  }
  let cuts = [];
  for (const p of pauses.sort((a, b) => b.gap - a.gap)) {
    if (cuts.length >= 6) break;
    if (cuts.some((c) => Math.abs(c - p.frame) < 40)) continue;
    if (levels.slice(p.right).filter((x, i) => x > gate(i + p.right)).length < 14) continue;
    if (levels.slice(0, p.left).filter((x, i) => x > gate(i)).length < 14) continue;
    cuts.push(p.frame);
  }
  const edges = [0, ...cuts.sort((a, b) => a - b).map((t) => t * hop), pcm.length];
  return edges.slice(1).map((end, i) => pcm.subarray(edges[i], end));
}
// Models have different vocabularies. Compare frame costs and the likelihood
// of emitted tokens, instead of using word count or an English dictionary.
function quality(m, l = 0, r = m?.frames) {
  if (!m) return 2;
  let sum = 0,
    k = 0,
    loss = 0;
  l = Math.max(0, l);
  r = Math.min(m.frames, r);
  for (let j = l; j < r; j++) sum += m.cost[j];
  for (const w of m.words)
    if (w.end >= l && w.at < r) {
      k += w.n;
      loss += w.loss;
    }
  return k ? sum / Math.max(1, r - l) + (0.19 * loss) / k : 1.4;
}
const mid = (w) => (w.at + w.end) / 2;
function result(lang, words) {
  return { lang, text: words.map((w) => w.word).join(" ") };
}
export function choose(es, en) {
  const a = quality(es),
    b = quality(en);
  const primary = a <= b ? "es" : "en",
    best = a <= b ? es : en;
  if (!best || Math.min(a, b) > 0.55) return [];
  const basic = [result(primary, best.words)];
  if (!es || !en || es.frames !== en.frames || best.frames < 52) return basic;
  const n = best.frames,
    window = 16,
    step = 6;
  const edges = [];
  for (let x = 0; x < n; x += step) {
    const l = x - window + 3,
      r = x + window + 3;
    if (l >= n || r <= 0) continue;
    const diff = quality(en, l, r) - quality(es, l, r);
    const lang = diff > 0.072 ? "es" : diff < -0.072 ? "en" : null;
    const prev = edges[edges.length - 1];
    if (lang && prev && prev.lang === lang) {
      prev.to = x + step;
      prev.votes++;
    } else if (lang) edges.push({ lang, start: x, to: x + step, votes: 1 });
  }
  // Changes must persist. Isolated proper names or silent intervals rarely
  // supply reliable evidence for a switch.
  const groups = [];
  for (const g of edges) {
    if (g.votes < 4) continue;
    const prev = groups[groups.length - 1];
    if (prev && prev.lang === g.lang) prev.to = g.to;
    else groups.push(g);
  }
  if (groups.length < 2) return basic;
  const spans = [];
  for (let i = 0; i < groups.length; i++) {
    const g = groups[i],
      m = g.lang === "es" ? es : en;
    const start = i ? (groups[i - 1].to + g.start) / 2 : 0;
    const end = i + 1 === groups.length ? n : (g.to + groups[i + 1].start) / 2;
    const words = m.words.filter((w) => mid(w) >= start && mid(w) < end);
    if (!words.length || quality(m, Math.floor(start), Math.ceil(end)) > 0.42) return basic;
    spans.push(result(g.lang, words));
  }
  return spans;
}
export function join(groups) {
  const parts = [];
  for (const group of groups)
    for (const item of group) {
      const prev = parts[parts.length - 1];
      if (prev && prev.lang === item.lang) prev.text += " " + item.text;
      else parts.push({ ...item });
    }
  return parts;
}
