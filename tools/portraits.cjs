/* Original WearDots vector art. Optional authoring tool: Node and sharp 0.34+.
 * The APK builds from the checked-in assets and does not require either tool. */
const sharp = require("sharp");
const fs = require("node:fs");
const path = require("node:path");
const root = path.resolve(__dirname, "..");
const dest = path.join(root, "portraits/res/drawable-nodpi");
const face = path.join(root, "face/src/main/res/drawable-nodpi");
const web = path.join(root, "docs/looks");
for (const dir of [dest, face, web]) fs.mkdirSync(dir, { recursive: true });
const orb = (x, y, a, b, c, attrs = "") =>
  '<ellipse cx="' +
  x +
  '" cy="' +
  y +
  '" rx="' +
  a +
  '" ry="' +
  b +
  '" fill="' +
  c +
  '" ' +
  attrs +
  "/>";
const shape = (d, c, attrs = "") =>
  '<path d="' + d + '" fill="' + c + '" ' + attrs + "/>";
const line = (d, c, w, attrs = "") =>
  shape(
    d,
    "none",
    'stroke="' +
      c +
      '" stroke-width="' +
      w +
      '" stroke-linecap="round" stroke-linejoin="round" ' +
      attrs,
  );
const flip = (s) =>
  s + '<g transform="translate(400 0) scale(-1 1)">' + s + "</g>";
const blur = (n, o) => 'filter="url(#blur' + n + ')" opacity="' + o + '"';
const gradient = (id, colors, x = 32, y = 18, r = 79) =>
  '<radialGradient id="' +
  id +
  '" cx="' +
  x +
  '%" cy="' +
  y +
  '%" r="' +
  r +
  '%">' +
  colors
    .map(
      (c, i) =>
        '<stop stop-color="#' +
        c +
        '" offset="' +
        Math.round((i * 100) / (colors.length - 1)) +
        '%"/>',
    )
    .join("") +
  "</radialGradient>";
const g = (id) => "url(#" + id + ")";
const ink = "#1d1826";
function shine(x, y, a = 7) {
  return (
    orb(x, y, a, a, "#fff", 'opacity=".975"') +
    orb(x + 12, y + 13, a * 0.46, a * 0.46, "#fff", 'opacity=".46"')
  );
}
function eye(x, y = 163, r = 22, h = 31) {
  return (
    orb(x, y + 3, r + 2, h + 3, "#4a231e", blur(4, 0.38)) +
    orb(x, y, r, h, g("eye")) +
    shine(x - r * 0.29, y - h * 0.42, r * 0.255)
  );
}
function blush(color = "#ff7653") {
  return flip(orb(101, 192, 24, 13, color, blur(7, 0.66)));
}
function smile(y = 201) {
  return line("M187 " + y + " q13 13 26 0", ink, 6);
}
const looks = {
  lime: {
    colors: ["f5ffc5", "d8ff78", "aff04a", "85ce24", "52a916"],
    body: "M17 225C19 126 83 71 136 59C202 42 289 49 347 119C420 208 389 300 331 333C304 351 277 350 248 340Q200 375 152 340C108 364 71 336 45 312Q14 277 17 225Z",
    behind: flip(
      line("M157 86Q152 56 128 35", "#8ed542", 12) +
        orb(125, 30, 20, 19, g("blue")) +
        orb(120, 23, 6, 5, "white", blur(2, 0.65)),
    ),
    extra: {
      base: blush(),
      eyes: flip(eye(146)),
      mouth: smile(),
      paws: flip(
        orb(143, 282, 38, 46, g("coat"), 'transform="rotate(-28 143 282)"'),
      ),
    },
    light: "M75 126Q103 77 183 69",
  },
  pearl: {
    colors: ["ffffff", "fcf5ff", "ebe5fe", "c4c2f1", "a09adc"],
    body: "M32 232C44 132 66 44 184 39C301 33 361 138 363 218C365 245 386 270 377 305C358 367 295 309 251 353C220 384 176 352 153 342C110 321 71 377 37 339C7 306 29 257 32 232Z",
    extra: {
      base: blush("#ff93a4"),
      eyes: flip(eye(151, 165, 20, 28)),
      mouth: orb(200, 207, 9, 13, g("eye")),
      mobile: flip(
        orb(144, 270, 24, 36, g("coat"), 'transform="rotate(31 144 270)"'),
      ),
      heart: shape(
        "M205 91q17 -25 28 -5q8 16 -28 31q-36 -15 -28 -31q11 -20 28 5",
        "#fc7a80",
        'transform="rotate(-13 205 99)"',
      ),
    },
    light: "M83 108Q116 59 179 54",
  },
  tide: {
    colors: ["adfbff", "50dafa", "24baff", "1383eb", "3652be"],
    body: "M25 215Q45 110 147 76C150 38 181 15 222 21C260 27 244 48 231 69Q320 73 362 151Q423 266 321 318Q212 377 102 324Q4 289 25 215Z",
    behind: flip(
      orb(38, 210, 32, 72, g("blue"), 'transform="rotate(22 38 210)"'),
    ),
    extra: {
      base: shape("M83 344 Q110 196 200 196Q294 196 319 344Z", g("ivory")),
      eyes: flip(eye(141, 165, 24, 29)),
      cheeks: blush("#ff8897"),
      mouth: smile(210),
      freckles:
        flip(orb(173, 123, 5, 4, "#c8fcff")) + orb(200, 109, 6, 6, "#ddffff"),
    },
    light: "M84 126Q103 102 144 91",
  },
  bloom: {
    colors: ["fff0ec", "ffbfe0", "ff88c7", "f5509e", "cf3e9b"],
    body: "M18 233Q0 178 58 143Q27 60 136 76C175 8 260 31 272 83Q372 59 359 151Q424 207 366 257Q364 339 285 328Q219 396 163 343Q75 376 66 294Q16 293 18 233Z",
    extra: {
      mobile: orb(200, 192, 122, 116, g("ivory")) + blush("#ef7a84"),
      eyes: flip(line("M130 174 q18 -34 37 0", ink, 11)),
      mouth:
        shape("M180 198Q200 207 220 198Q214 230 200 229Q186 230 180 198", ink) +
        orb(200, 221, 10, 6, "#f98197"),
    },
    light: "M156 73Q189 38 232 58",
  },
  ember: {
    colors: ["fffabe", "ffe284", "ffba4b", "f78a2a", "df531e"],
    body: "M19 220C20 111 111 54 198 54C300 54 387 120 382 223C378 311 312 343 198 348Q13 353 19 220Z",
    behind: flip(
      orb(115, 86, 57, 57, g("coat")) + orb(116, 93, 37, 38, "#bd5525"),
    ),
    extra: {
      base: blush("#ff6041"),
      eyes: flip(eye(137, 165, 18, 23)),
      muzzle: orb(200, 213, 57, 49, g("ivory")),
      mouth: line("M200 210v10m-17 4q8 11 17 -4q10 15 18 4", ink, 4.8),
      nose: shape(
        "M182 197Q200 191 218 197Q223 205 200 215Q177 205 182 197",
        g("eye"),
      ),
      brows: flip(line("M123 124q13 -9 24 -6", "#a74b1c", 7)),
    },
    light: "M85 122Q109 87 161 78",
  },
  nova: {
    colors: ["fff0ff", "dbbdff", "aa83ff", "8b5ef0", "4d39bb"],
    body: "M43 221C26 123 81 56 168 47C267 36 349 91 362 202Q379 305 260 341Q69 368 43 221Z",
    behind: line(
      "M61 266 C-26 263 8 190 174 146 C354 97 431 130 348 202",
      "#ffca56",
      19,
    ),
    extra: {
      base: blush("#ff8cc1"),
      eyes:
        eye(146, 165, 22, 27) +
        line("M233 162q22 -16 40 -2m-39 3l30 12", ink, 8),
      mouth: smile(),
      star: shape(
        "M226 79Q246 81 246 53Q257 82 279 74Q253 85 258 110Q247 89 226 79",
        "#fff1aa",
      ),
    },
    front:
      line("M15 245C60 336 420 229 385 146", "#ffda66", 18) +
      line("M22 245C76 313 397 232 383 153", "#fff3af", 4) +
      orb(287, 245, 19, 19, g("orange")),
    light: "M103 100Q139 60 197 65",
  },
  pip: {
    colors: ["8a8bba", "585880", "373856", "25253e", "14172c"],
    body: "M49 121L61 38Q64 9 91 23L154 68Q201 60 246 68L309 23Q336 9 339 38L351 121Q402 189 371 249Q352 291 303 305L308 366H92L97 305Q48 291 29 249Q-2 189 49 121Z",
    extra: {
      base:
        flip(
          shape("M78 84L77 41Q78 34 89 40L130 73Q97 83 78 101Z", "#fd9a9c"),
        ) +
        shape(
          "M93 344Q103 294 127 288C82 217 169 220 191 176Q200 154 209 176C231 220 318 217 273 288Q297 294 307 344Z",
          g("ivory"),
        ),
      eyes: flip(orb(141, 163, 32, 36, g("orange")) + eye(142, 163, 23, 32)),
      mobile: flip(
        line("M75 189l42 10m-39 13l37 1", "#eeeafa", 4, 'opacity=".88"'),
      ),
      mouth: line("M200 217v7m-17 3q8 11 17 -3q10 14 18 3", ink, 4),
      nose: shape("M187 209q13 -6 26 0q0 6 -13 12q-13 -6 -13 -12", "#ec7682"),
      stripe: line("M195 77l5 19 7 -20", "#25213b", 10),
    },
    light: "M128 99Q143 90 172 86",
  },
};
function svg(o) {
  return (
    '<svg width="800" height="800" viewBox="0 0 400 400" xmlns="http://www.w3.org/2000/svg"><defs>' +
    [2, 4, 7, 9]
      .map(
        (n) =>
          '<filter id="blur' +
          n +
          '" x="-60%" y="-130%" width="220%" height="360%"><feGaussianBlur stdDeviation="' +
          n +
          '"/></filter>',
      )
      .join("") +
    gradient("coat", o.colors) +
    gradient("blue", ["f3ffff", "5cd3ff", "3985e5"]) +
    gradient("eye", ["494452", "241f2c", "15131a", "100f15", "211e28"]) +
    gradient("ivory", ["fffef3", "fff6db", "ffe3c6"]) +
    gradient("orange", ["ffffbd", "ffd15d", "ff8e33"]) +
    '<clipPath id="inside">' +
    shape(o.body, "white") +
    "</clipPath></defs>" +
    (o.behind || "") +
    shape(o.body, g("coat")) +
    '<g clip-path="url(#inside)">' +
    line(o.light, "#fff", 13, blur(9, 0.6)) +
    Object.values(o.extra).join("") +
    line(o.body, "#ffffff", 10, blur(7, 0.24)) +
    "</g>" +
    (o.front || "") +
    "</svg>"
  );
}
async function main() {
  for (const [name, o] of Object.entries(looks)) {
    const buf = Buffer.from(svg(o));
    const data = await sharp(buf)
      .resize(548, 548)
      .webp({ quality: 95, effort: 6 })
      .toBuffer();
    fs.writeFileSync(path.join(dest, name + ".webp"), data);
    await sharp(buf)
      .resize(440, 440)
      .webp({ quality: 92 })
      .toFile(path.join(web, name + ".webp"));
  }
  const layer = (input, left, top) => ({ input, left, top });
  const art = await sharp(path.join(dest, "lime.webp"))
    .resize(404, 404)
    .extract({ left: 4, top: 0, width: 396, height: 333 })
    .png()
    .toBuffer();
  const type = Buffer.from(
    '<svg width="396" height="396" xmlns="http://www.w3.org/2000/svg"><g fill="#fff" font-family="sans-serif" text-anchor="middle" font-weight="500"><text x="198" y="70" font-size="41">10:08</text><text x="82" y="107" font-size="28">12</text></g></svg>',
  );
  await sharp({
    create: { width: 396, height: 396, channels: 4, background: "#000" },
  })
    .composite([
      layer(art, 0, 63),
      ...[
        ["phone", 266, 48],
        ["chat", 41, 254],
        ["mic", 259, 254],
        ["sky", 34, 48],
      ].map(([n, x, y]) => layer(path.join(face, n + ".png"), x, y)),
      layer(type, 0, 0),
      {
        input: Buffer.from(
          '<svg width="396" height="396" xmlns="http://www.w3.org/2000/svg"><circle cx="198" cy="198" r="198"/></svg>',
        ),
        blend: "dest-in",
      },
    ])
    .png()
    .toFile(path.join(face, "preview.png"));
}
module.exports = { looks, svg, flip, eye, line, orb, ink, shape };
if (require.main === module)
  main().catch((e) => {
    console.error(e);
    process.exitCode = 1;
  });
