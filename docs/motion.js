"use strict";
// The web preview has no microphone or sound. The same pose rules are in Reaction.java.
// A fixed series of syllables, including the pauses, makes every preview reproducible.
const WearMotion = (() => {
  const lips = [201, 201, 210, 198, 223, 201, 226];
  const syllables = [
    [90, 150, 0.53],
    [227, 254, 0.92],
    [522, 165, 0.55],
    [732, 135, 0.67],
    [868, 260, 0.8],
    [1360, 242, 0.81],
    [1580, 121, 0.42],
    [1711, 202, 0.71],
    [1915, 227, 0.9],
    [2180, 190, 0.65],
    [2440, 263, 0.88],
    [2643, 139, 0.48],
  ];
  const period = 4920;
  const { sin, exp, min, max, PI, floor } = Math;

  function voice(ms) {
    const t = ms % 3070;
    let n = 0;
    for (const [start, span, peak] of syllables)
      if (t > start && t < start + span)
        n = max(n, peak * sin((PI * (t - start)) / span) ** 0.72);
    return n;
  }

  function blink(ms) {
    if (ms < 0 || ms > 188) return 0;
    return ms < 78 ? ms / 78 : (188 - ms) / 110;
  }

  function pose() {
    return { history: new Float32Array(5), level: 0, attention: 0, accent: 0 };
  }

  function advance(p, now, mode, input) {
    const dt = p.time === undefined ? 45 : max(0, min(220, now - p.time));
    p.time = now;
    if (mode !== p.mode) {
      p.mode = mode;
      p.entered = now;
      p.level = p.accent = 0;
      p.history.fill(0);
      p.sampled = now - 60;
      p.voiced = now - 400;
    }
    const age = now - p.entered,
      beat = now % period;
    const listen = mode === "listen",
      talk = mode === "talk",
      wait = mode === "wait";
    if (input > p.level + 0.18) p.accent = max(p.accent, input - p.level);
    p.level =
      input + (p.level - input) * exp(-dt / (input > p.level ? 25 : 67));
    if (p.level < 0.012) p.level = 0;
    if (now - p.sampled >= 55) {
      p.history.copyWithin(1, 0, 4);
      p.sampled = now;
    }
    p.history[0] = p.level;
    p.accent *= exp(-dt / 152);
    p.attention = +listen + (p.attention - listen) * exp(-dt / 121);
    const turn = beat < 1080 ? sin((beat * PI) / 1080) : 0;
    const sign = floor(now / period) % 2 === 0 ? -1 : 1;
    const inhale = sin(age * 0.0036);
    const speech = talk ? p.level : 0;
    const focus = p.attention * (0.81 + 0.19 * inhale);
    const fidget = mode === "idle" ? turn * turn : 0;
    const nod = listen ? p.level + p.accent : speech * 0.88;
    p.tilt =
      sign * fidget * 3.25 +
      focus * (-8.5 + 3.55 * nod) +
      speech * (2.7 * sin(age * 0.009)) +
      (wait ? 4 * sin(age * 0.003) : 0);
    p.rise =
      -5 * fidget -
      7 * p.attention -
      (listen || talk ? 2.9 * inhale : 0) +
      (listen ? 9 * nod : -11 * speech - 4 * p.accent) +
      (wait ? 3 * sin(age * 0.005) : 0);
    p.x =
      sign * fidget * 6.8 + focus * 6.5 + (wait ? 10 * sin(age * 0.003) : 0);
    p.y = -3 * fidget - focus * 6 + nod * 3 + (wait ? -7 : 0);
    p.detail =
      4.8 * fidget +
      p.attention * 5 +
      nod * 7 +
      speech * 5 +
      p.accent * 6 -
      (wait ? 4 * sin(age * 0.004) : 0);
    let close = blink(beat - 686);
    if (floor(now / period) % 3 === 2) close = max(close, blink(beat - 931));
    if (listen && age < 600) close = 0;
    p.eye = close > 0.52 ? 2 : wait || listen || talk ? 1 : 0;
    p.scale =
      p.eye === 2
        ? 1
        : (1 + focus * 0.12 + p.accent * 0.06) * max(0.5, 1 - close * 0.89);
    p.mouth = wait ? 3 : listen ? 1 : talk ? 2 : 0;
    if (speech > 0.087) {
      p.voiced = now;
      const round = sin(age * 0.017) + 0.61 * sin(age * 0.0073) < -0.15;
      p.mouth = (round ? 10 : 4) + min(5, floor(speech * 6.15));
    }
    p.row = listen ? 1 : talk && now - p.voiced < 190 ? 2 : wait ? 3 : 0;
    p.frame = p.row
      ? floor(age / [0, 185, 122, 175][p.row]) % 6
      : beat < 1750
        ? floor(beat / 292)
        : 0;
    return p;
  }

  function tilt(g, deg, y) {
    g.translate(200, y);
    g.rotate((deg * PI) / 180);
    g.translate(-200, -y);
  }

  function detail(g, rig, i, p) {
    g.save();
    if (i === 0) tilt(g, -p.detail * 0.55, 88);
    if (i === 1) g.translate(0, -p.detail * 1.8);
    if (i === 2) tilt(g, p.detail * 0.66, 205);
    if (i === 3) g.translate(p.x * 0.54, p.y * 0.7);
    if (i === 4) g.translate(0, -p.detail * 0.75);
    if (i === 5) tilt(g, -p.detail * 0.32, 226);
    if (i === 6) g.translate(p.x * 0.7, p.y * 0.6 - p.detail * 0.35);
    g.drawImage(rig, 400, 0, 400, 400, 0, 0, 400, 400);
    g.restore();
  }

  function character(g, rig, i, p) {
    g.translate(0, p.rise);
    tilt(g, p.tilt, 258);
    const behind = i === 0 || i === 2 || i === 4;
    if (behind) detail(g, rig, i, p);
    g.drawImage(rig, 0, 0, 400, 400, 0, 0, 400, 400);
    if (!behind && i !== 5) detail(g, rig, i, p);
    g.drawImage(
      rig,
      0,
      400 + 132 * p.eye,
      400,
      132,
      p.x,
      165 + p.y - 66 * p.scale,
      400,
      132 * p.scale,
    );
    g.drawImage(
      rig,
      400 + 100 * (p.mouth % 4),
      400 + 100 * floor(p.mouth / 4),
      100,
      100,
      150 + p.x * 0.56,
      lips[i] - 40 + p.y * 0.5,
      100,
      100,
    );
    if (i === 5) detail(g, rig, i, p);
  }

  function meter(g, p, speaker, compact) {
    g.save();
    g.strokeStyle = g.fillStyle = speaker ? "#c8adff" : "#63edba";
    for (const [r, alpha] of [
      [192 + p.level * 18, 24],
      [211 + p.level * 16, 15],
    ]) {
      g.globalAlpha = alpha / 255;
      g.beginPath();
      g.arc(200, 200, r, 0, PI * 2);
      g.fill();
    }
    if (compact) {
      g.lineWidth = 12;
      g.globalAlpha = (72 + p.level * 165) / 255;
      g.beginPath();
      g.arc(200, 200, 199 + p.level * 16, 0, PI * 2);
      g.stroke();
      g.restore();
      return;
    }
    g.lineWidth = 18;
    g.lineCap = "round";
    for (let k = 0; k < 4; k++) {
      const value = p.history[speaker ? k : 3 - k];
      const x = 244 + 32 * k,
        h = 1 + [44, 81, 55, 33][k] * value;
      g.globalAlpha = (116 + 111 * value - k * 12) / 255;
      g.beginPath();
      for (const side of [-1, 1]) {
        g.moveTo(200 + side * x, 200 - h);
        g.lineTo(200 + side * x, 200 + h);
      }
      g.stroke();
    }
    g.restore();
  }

  // The same 400-unit coordinate system as the watch. Static images stay in the DOM.
  function paint(g, rig, sheet, i, p, compact = false) {
    g.save();
    if (p.mode === "listen" || p.mode === "talk")
      meter(g, p, p.mode === "talk", compact);
    if (rig) character(g, rig, i, p);
    else if (sheet) {
      const n = sheet.width / 6;
      g.translate(0, p.rise * 0.77);
      tilt(g, p.tilt * 0.65, 290);
      g.drawImage(sheet, p.frame * n, p.row * n, n, n, 0, 0, 400, 400);
    }
    g.restore();
  }

  function mount(parent, i, url, sheet, reduce) {
    const canvas = document.createElement("canvas");
    canvas.width = 800;
    canvas.height = 520;
    canvas.className = "reaction";
    canvas.setAttribute("aria-hidden", "true");
    parent.append(canvas);
    const g = canvas.getContext("2d");
    const source = url ? new Image() : null;
    const p = pose(),
      origin = performance.now();
    let rig = null,
      mode = "idle",
      from = origin,
      timer,
      raf,
      disposed = false;
    function stop() {
      clearTimeout(timer);
      cancelAnimationFrame(raf);
    }
    function render() {
      stop();
      if (disposed || !parent.isConnected || document.hidden || parent.hidden)
        return;
      const now = performance.now(),
        elapsed = now - origin;
      const active = mode === "talk" || mode === "listen";
      const moving = !reduce.matches;
      const layered = (rig || sheet) && moving;
      parent.classList.toggle("layered", !!layered);
      parent.dataset.reaction = mode;
      g.clearRect(0, 0, 800, 520);
      if (!active && !layered) return;
      const level = active && moving ? voice(now - from) : 0;
      advance(p, elapsed, mode, level);
      if (!moving) {
        p.level = 0;
        p.history.fill(0);
      }
      g.save();
      g.translate(200, 60);
      paint(
        g,
        moving ? rig : null,
        moving ? sheet : null,
        i,
        p,
        parent.classList.contains("narrator"),
      );
      g.restore();
      if (!moving) return;
      const t = elapsed % period;
      const delay = active
        ? 26
        : mode === "wait"
          ? 54
          : t < 1100
            ? 39
            : sheet && t < 1880
              ? 89
              : period - t;
      timer = setTimeout(() => {
        raf = requestAnimationFrame(render);
      }, delay);
    }
    if (source) {
      source.onload = () => {
        if (source.naturalWidth === 800 && source.naturalHeight === 800)
          rig = source;
        render();
      };
      source.src = url;
    }
    reduce.addEventListener("change", render);
    document.addEventListener("visibilitychange", render);
    render();
    return {
      show(next) {
        if (next === mode) return;
        mode = next;
        from = performance.now();
        render();
      },
      close() {
        disposed = true;
        stop();
        if (source) source.onload = null;
        reduce.removeEventListener("change", render);
        document.removeEventListener("visibilitychange", render);
      },
    };
  }
  return { mount, pose, advance, paint, voice };
})();
