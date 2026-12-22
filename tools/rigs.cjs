/* Pose layers for the seven original WearDots portraits. Run with node tools/rigs.cjs.
 * One 800px sheet per character. The browser and APK read the same files.
 * Top: body and moving detail. Bottom: three eye strips and sixteen mouth shapes. */
const sharp = require("sharp");
const fs = require("node:fs");
const path = require("node:path");
const {
  looks,
  svg,
  flip,
  eye,
  line,
  orb,
  ink,
  shape,
} = require("./portraits.cjs");
const directory = path.resolve(__dirname, "../docs/rigs");
const at = (x, y, s) => `<g transform="translate(${x} ${y})">${s}</g>`;

function speech(width, height, round) {
  const w = width / 2,
    h = height;
  // Rounded vowels and broad smiles have different corners even at equal volume.
  const lip = round
    ? `M${-w} ${h * 0.46} C${-w} ${-h * 0.28} ${w} ${-h * 0.28} ${w} ${h * 0.46}
       C${w} ${h * 1.18} ${-w} ${h * 1.18} ${-w} ${h * 0.46}Z`
    : `M${-w} 2 Q${-w} -2 ${-w + 5} 0 Q0 ${Math.min(6, h * 0.25)} ${w - 5} 0 Q${w} -2 ${w} 2
       C${w * 0.78} ${h * 1.32} ${-w * 0.78} ${h * 1.32} ${-w} 2Z`;
  let cavity = shape(lip, ink, `stroke="${ink}" stroke-width="2.5"`);
  if (h > 11) cavity += orb(0, h * 0.78, w * 0.55, h * 0.155, "#ff8495");
  if (h > 21 && !round)
    cavity += line(
      `M${-w * 0.57} 5 q${w * 0.57} 3 ${w * 1.14} 0`,
      "#fff8ec",
      4,
    );
  return cavity;
}

function atlas(name, o, i) {
  const { eyes, mouth, nose = "", mobile = "", ...attached } = o.extra;
  const base = svg({
    ...o,
    extra: attached,
    behind: name === "nova" ? o.behind : "",
    front: "",
  });
  const full = base.slice(base.indexOf("</defs>") + 7, -6);
  const defs = base.slice(base.indexOf("<defs>"), base.indexOf("</defs>") + 7);
  let layers = full + at(400, 0, mobile || o.front || o.behind);
  const cx = [146, 151, 141, 149, 137, 146, 142][i];
  let alert = eyes;
  if (name === "bloom" || name === "nova") alert = flip(eye(cx, 165, 20, 27));
  const blink = flip(
    line(`M${cx - 18} 168 q18 14 36 0`, name === "pip" ? "#ffc659" : ink, 10),
  );
  for (const [row, part] of [eyes, alert, blink].entries())
    layers += at(0, 400 + row * 132 - 99, part);
  const y = [201, 201, 210, 198, 223, 201, 226][i];
  const animal = !!nose;
  const withNose = (s) =>
    animal ? line(`M200 ${y - 13}v14`, ink, 5) + s + nose : s;
  const smile = (w, bend) =>
    line(`M${200 - w} ${y} q${w} ${bend} ${2 * w} 0`, ink, 6);
  const poses = [
    mouth + nose,
    animal ? mouth + nose : name === "pearl" ? mouth : smile(16, 15),
    withNose(smile(12, 4)),
    animal ? mouth + nose : at(200, y, speech(16, 16, true)),
  ];
  for (const rounded of [false, true])
    for (let n = 0; n < 6; n++) {
      let h = (rounded ? 10 : 7) + n * (animal ? 4 : 6.4);
      let w = (rounded ? 15 : 28) + n * (rounded ? 2.7 : 4.4);
      poses.push(
        withNose(at(200, y + (animal ? 0 : -n * 1.4), speech(w, h, rounded))),
      );
    }
  for (const [k, expression] of poses.entries()) {
    layers += at(
      400 + (k % 4) * 100 - 150,
      400 + Math.floor(k / 4) * 100 + 40 - y,
      expression,
    );
  }
  return `<svg width="1600" height="1600" viewBox="0 0 800 800" xmlns="http://www.w3.org/2000/svg">${defs}${layers}</svg>`;
}
async function main() {
  fs.mkdirSync(directory, { recursive: true });
  let i = 0;
  for (const [name, o] of Object.entries(looks)) {
    const input = Buffer.from(atlas(name, o, i++));
    await sharp(input)
      .resize(800, 800)
      .webp({ quality: 96, effort: 6 })
      .toFile(path.join(directory, "rig_" + name + ".webp"));
  }
}
main().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
