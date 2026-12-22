"use strict";

// Decode only the selected file. Inspect dimensions before invoking the browser's image codec.
function pictureDimensions(arrayBuffer) {
  const view = new DataView(arrayBuffer);
  const str = (i, n) =>
    String.fromCharCode(...new Uint8Array(arrayBuffer, i, n));
  const le24 = (i) => view.getUint16(i, true) + 65536 * view.getUint8(i + 2);
  if (
    view.getUint32(0) === 0x89504e47 &&
    view.getUint32(4) === 0x0d0a1a0a &&
    str(12, 4) === "IHDR"
  )
    return [view.getUint32(16), view.getUint32(20), "image/png"];
  if (str(0, 4) === "RIFF" && str(8, 4) === "WEBP") {
    if (str(12, 4) === "VP8X")
      return [le24(24) + 1, le24(27) + 1, "image/webp"];
    if (str(12, 4) === "VP8L") {
      const p = view.getUint32(21, true);
      return [1 + (p & 16383), 1 + ((p >>> 14) & 16383), "image/webp"];
    }
    if (str(12, 4) === "VP8 ")
      return [
        view.getUint16(26, true) & 16383,
        view.getUint16(28, true) & 16383,
        "image/webp",
      ];
  }
  if (view.getUint16(0) === 0xffd8) {
    let i = 2;
    while (i + 8 < view.byteLength && view.getUint8(i) === 255) {
      while (i < view.byteLength && view.getUint8(i) === 255) i++;
      const tag = view.getUint8(i++);
      if (tag === 218 || tag === 217) break;
      if (tag >= 192 && tag <= 207 && ![196, 200, 204].includes(tag))
        return [view.getUint16(i + 5), view.getUint16(i + 3), "image/jpeg"];
      const offset = view.getUint16(i);
      if (offset < 2) break;
      i += offset;
    }
  }
  throw new Error("Unknown picture");
}

// Remove only a uniform, edge-connected color. Never remove matching colors inside the subject.
function clearBackdrop(image) {
  const { data, width: w, height: h } = image;
  const count = w * h,
    visited = new Uint8Array(count),
    queue = new Int32Array(count);
  let first = 0,
    last = 0,
    most = 0,
    bg;
  const samples = new Map();
  const neighbors = (i, add) => {
    if (i % w) add(i - 1);
    if (i % w !== w - 1) add(i + 1);
    if (i >= w) add(i - w);
    if (i < count - w) add(i + w);
  };
  function enqueue(i) {
    if (!visited[i]) {
      visited[i] = 1;
      queue[last++] = i;
    }
  }
  for (let i = 0; i < w; i++) {
    enqueue(i);
    enqueue(count - i - 1);
  }
  for (let i = 1; i < h - 1; i++) {
    enqueue(i * w);
    enqueue(i * w + w - 1);
  }
  const edges = [];
  while (first < last) {
    const i = queue[first++],
      j = 4 * i;
    if (data[j + 3] < 128) {
      neighbors(i, enqueue);
      continue;
    }
    edges.push(i);
    const key =
      (data[j] >> 4) * 256 + (data[j + 1] >> 4) * 16 + (data[j + 2] >> 4);
    const s = samples.get(key) || [0, 0, 0, 0];
    s[0] += data[j];
    s[1] += data[j + 1];
    s[2] += data[j + 2];
    s[3]++;
    samples.set(key, s);
    if (s[3] > most) {
      most = s[3];
      bg = s;
    }
  }
  if (!bg || most < edges.length * 0.32) return false;
  const color = bg.slice(0, 3).map((v) => v / most);
  first = last = 0;
  visited.fill(0);
  edges.forEach(enqueue);
  while (first < last) {
    const i = queue[first++],
      j = i * 4;
    const d = Math.max(
      Math.abs(data[j] - color[0]),
      Math.abs(data[j + 1] - color[1]),
      Math.abs(data[j + 2] - color[2]),
    );
    if (data[j + 3] < 128 || d <= 16) {
      data[j] = data[j + 1] = data[j + 2] = data[j + 3] = 0;
      neighbors(i, enqueue);
    } else if (d < 34) data[j + 3] = Math.round((data[j + 3] * (d - 16)) / 18);
  }
  return true;
}

// Only copy the four rows the watch can display and the optional neutral cell.
// The download has the familiar sheet dimensions, with all other cells left blank.
function petAnimation(image, visiblePixels) {
  const rows = [0, 6, 7, 8],
    n = 192;
  const scratch = document.createElement("canvas");
  scratch.width = 192;
  scratch.height = 208;
  const scan = scratch.getContext("2d", { willReadFrequently: true });
  let left = 192,
    right = 0,
    top = 208,
    bottom = 0,
    animated = false;
  const groups = rows.map((row) => {
    const boxes = [];
    for (let i = 0; i < 6; i++) {
      scan.clearRect(0, 0, 192, 208);
      scan.drawImage(image, i * 192, row * 208, 192, 208, 0, 0, 192, 208);
      const box = visiblePixels(
        scan.getImageData(0, 0, 192, 208).data,
        192,
        208,
      );
      if (!box) continue;
      boxes[i] = { ...box, x0: i * 192, y0: row * 208 };
      left = Math.min(left, box.x);
      right = Math.max(right, box.x + box.w);
      top = Math.min(top, box.y);
      bottom = Math.max(bottom, box.y + box.h);
    }
    if (boxes.filter(Boolean).length > 1) animated = true;
    return boxes;
  });
  if (!animated || !groups[0][0]) return null;
  const sheet = document.createElement("canvas");
  sheet.width = n * 6;
  sheet.height = n * 4;
  const g = sheet.getContext("2d");
  const scale = (n - 4) / Math.max(right - left, bottom - top);
  for (let r = 0; r < 4; r++)
    for (let f = 0; f < 6; f++) {
      const row = groups[r][0] ? groups[r] : groups[0];
      let col = f;
      while (col > 0 && !row[col]) col--;
      const box = row[col];
      const x = f * n + n / 2 + (box.x - (left + right) / 2) * scale;
      const y = r * n + n / 2 + (box.y - (top + bottom) / 2) * scale;
      g.drawImage(
        image,
        box.x0 + box.x,
        box.y0 + box.y,
        box.w,
        box.h,
        x,
        y,
        box.w * scale,
        box.h * scale,
      );
    }
  function save() {
    const file = document.createElement("canvas");
    file.width = 1536;
    file.height = image.height;
    const g = file.getContext("2d");
    for (const row of rows) {
      const w = (row === 0 && image.height === 2288 ? 7 : 6) * 192;
      g.drawImage(image, 0, 208 * row, w, 208, 0, 208 * row, w, 208);
    }
    return file.toDataURL("image/png");
  }
  return { sheet, save };
}

function setupStudio({ $, t, onPicture, onPet }) {
  const dialog = $("studio"),
    canvas = $("crop"),
    ctx = canvas.getContext("2d", { willReadFrequently: true });
  const side = canvas.width,
    half = side / 2,
    zoom = $("zoom"),
    round = $("roundCrop");
  const input = $("photoInput"),
    status = $("imageStatus");
  let pet = null,
    cycle = 0,
    mode = "idle",
    still = "";
  const keep = $("keepMotion"),
    controls = $("behaviors");
  const animated = () => !!pet && keep.checked;
  const labels = {
    idle: ["Idle", "En calma"],
    listen: ["Listen", "Escuchar"],
    talk: ["Talk", "Hablar"],
    wait: ["Think", "Pensar"],
  };
  function runPet(next) {
    mode = next;
    clearTimeout(cycle);
    for (const button of controls.children)
      button.setAttribute(
        "aria-pressed",
        String(button.dataset.state === mode),
      );
    const start = performance.now(),
      p = WearMotion.pose();
    function sample() {
      if (!dialog.open || !animated()) return;
      if (!document.hidden) {
        const ms = reduce.matches ? 0 : performance.now() - start;
        const level =
          mode === "listen" || mode === "talk" ? WearMotion.voice(ms) : 0;
        WearMotion.advance(p, ms, mode, level);
        ctx.clearRect(0, 0, side, side);
        ctx.save();
        ctx.translate(half, half);
        ctx.scale(side / 740, side / 740);
        ctx.translate(-200, -200);
        WearMotion.paint(ctx, null, pet.sheet, -1, p);
        ctx.restore();
      }
      cycle = setTimeout(sample, document.hidden || reduce.matches ? 450 : 40);
    }
    sample();
  }
  for (const b of controls.children) b.onclick = () => runPet(b.dataset.state);

  function configure() {
    clearTimeout(cycle);
    const moving = animated();
    $("petTools").hidden = !pet;
    controls.hidden = !moving;
    $("cropTools").hidden = moving;
    round.parentElement.hidden = moving;
    $("resetCrop").hidden = moving;
    canvas.classList.toggle("animated", moving);
    $("editorHelp").textContent = moving
      ? t(
          "Try your pet’s reactions. The watch uses these four sets of poses.",
          "Prueba las reacciones. El reloj usa estos cuatro grupos de poses.",
        )
      : poses.length
        ? t("Pick a still for your watch.", "Elige una pose para tu reloj.")
        : t(
            "Drag to frame your picture. Zoom in to leave out anything private.",
            "Arrastra para encuadrar. Acerca la imagen para dejar fuera lo privado.",
          );
    $("accept").textContent = moving
      ? t("Save pet & preview", "Guardar mascota y probar")
      : tr("savePreview");
    $("saveHelp").textContent = moving
      ? t(
          "Saves the selected pose sets and the resting picture in one PNG in Downloads. Nothing is uploaded.",
          "Guarda las poses y la imagen de reposo en un PNG en Descargas. No se sube nada.",
        )
      : tr("saveHelp");
    canvas.setAttribute(
      "aria-label",
      moving
        ? t("Pet preview", "Vista previa de mascota")
        : t(
            "Crop preview. Drag or use the arrow keys to reposition.",
            "Vista previa. Arrastra o usa las flechas para mover.",
          ),
    );
    pose = 0;
    if (moving) round.checked = false;
    position();
    if (moving) {
      still = canvas.toDataURL("image/png");
      $("poseControls").hidden = true;
      runPet("idle");
    }
  }
  keep.onchange = configure;

  let source = null,
    region = null,
    poses = [],
    pose = 0,
    generation = 0,
    drag = null;
  let x = 0,
    y = 0,
    turn = 0,
    base = 1;
  const say = (s = "") => {
    status.textContent = s;
    status.hidden = !s;
  };
  function clear() {
    generation++;
    clearTimeout(cycle);
    pet = null;
    still = "";
    source?.close();
    source = region = drag = null;
    poses = [];
    pose = 0;
    input.value = "";
    ctx.clearRect(0, 0, side, side);
    $("studioStart").hidden = false;
    $("editor").hidden = true;
    dialog.classList.remove("over");
    say();
  }
  function show() {
    clear();
    dialog.showModal();
    $("drop").focus({ preventScroll: true });
    dialog.scrollTop = 0;
  }
  function localizePet() {
    controls.setAttribute(
      "aria-label",
      t("Preview reactions", "Probar reacciones"),
    );
    for (const b of controls.children)
      b.textContent = t(...labels[b.dataset.state]);
    $("motionLabel").textContent = t("Keep animation", "Conservar animación");
  }
  function localize() {
    localizePet();
    const labels = {
      closeStudio: t("Close", "Cerrar"),
      crop: t(
        "Crop preview. Drag or use the arrow keys to reposition.",
        "Vista previa. Arrastra o usa las flechas para mover.",
      ),
      zoom: t("Zoom", "Ampliación"),
      zoomOut: t("Zoom out", "Alejar"),
      zoomIn: t("Zoom in", "Acercar"),
      rotate: t("Rotate", "Girar"),
      prevPose: t("Previous pose", "Pose anterior"),
      nextPose: t("Next pose", "Siguiente pose"),
    };
    for (const [id, label] of Object.entries(labels)) {
      $(id).setAttribute("aria-label", label);
      $(id).title = label;
    }
  }
  function paint() {
    if (!source || !region) return;
    const scale = base * 2 ** ((Number(zoom.value) - 20) / 20);
    const w = region.w * scale,
      h = region.h * scale;
    const dx = (turn % 2 ? h : w) / 2,
      dy = (turn % 2 ? w : h) / 2;
    x = Math.max(-dx - half + 8, Math.min(x, dx + half - 8));
    y = Math.max(-dy - half + 8, Math.min(y, dy + half - 8));
    ctx.clearRect(0, 0, side, side);
    ctx.save();
    if (round.checked) {
      ctx.beginPath();
      ctx.arc(half, half, half, 0, 2 * Math.PI);
      ctx.clip();
    }
    ctx.translate(x + half, y + half);
    ctx.rotate((turn * Math.PI) / 2);
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = "high";
    ctx.drawImage(
      source,
      region.x,
      region.y,
      region.w,
      region.h,
      -w / 2,
      -h / 2,
      w,
      h,
    );
    ctx.restore();
    if ($("cutout").checked) {
      const image = ctx.getImageData(0, 0, side, side);
      if (clearBackdrop(image) && visiblePixels(image.data, side, side)) {
        ctx.putImageData(image, 0, 0);
        say();
      } else
        say(
          t(
            "No plain edge detected. Try another crop.",
            "No se encontró un borde liso. Prueba otro recorte.",
          ),
        );
    }
    canvas.classList.toggle("round", round.checked);
  }
  function visiblePixels(data, w, h) {
    let minX = w,
      minY = h,
      maxX = -1,
      maxY = -1;
    for (let j = 0; j < h; j++)
      for (let i = 0; i < w; i++) {
        if (data[4 * (j * w + i) + 3] <= 8) continue;
        minX = Math.min(minX, i);
        minY = Math.min(minY, j);
        maxX = Math.max(maxX, i);
        maxY = Math.max(maxY, j);
      }
    return maxX - minX < 2 || maxY - minY < 2
      ? null
      : { x: minX, y: minY, w: maxX - minX + 1, h: maxY - minY + 1 };
  }
  function frames(bitmap) {
    if (bitmap.width !== 1536 || ![1872, 2288].includes(bitmap.height))
      return [];
    const sample = document.createElement("canvas");
    sample.width = 192;
    sample.height = 208;
    const g = sample.getContext("2d", { willReadFrequently: true });
    const found = [];
    function add(row, col) {
      g.clearRect(0, 0, 192, 208);
      g.drawImage(bitmap, col * 192, row * 208, 192, 208, 0, 0, 192, 208);
      const bounds = visiblePixels(
        g.getImageData(0, 0, 192, 208).data,
        192,
        208,
      );
      if (bounds)
        found.push({
          ...bounds,
          x: bounds.x + col * 192,
          y: bounds.y + row * 208,
        });
      return !!bounds;
    }
    // Prefer the optional still on eleven-row sheets. Offer one representative pose per row.
    if (bitmap.height === 2288) add(0, 6);
    for (let r = 0; r < bitmap.height / 208; r++) {
      for (const col of [0, 1, 2, 3, 4, 5, 6, 7]) if (add(r, col)) break;
    }
    if (!found.length) throw new Error("Empty pet");
    return found;
  }
  function position() {
    turn = x = y = 0;
    zoom.value = "20";
    region = poses.length
      ? poses[pose]
      : { x: 0, y: 0, w: source.width, h: source.height };
    const extent = round.checked
      ? Math.min(region.h, region.w)
      : Math.max(region.h, region.w);
    base = side / extent;
    $("poseControls").hidden = poses.length < 2;
    $("poseLabel").textContent =
      t("Pose ", "Pose ") + (pose + 1) + " / " + poses.length;
    say();
    paint();
  }
  async function load(file) {
    if (!file) return;
    if (!dialog.open) show();
    const ticket = ++generation;
    say(t("Opening picture…", "Abriendo imagen…"));
    let next;
    try {
      if (!file.size || file.size > 20 * 1024 * 1024) throw new Error("Size");
      const bytes = await file.arrayBuffer();
      const [w, h, type] = pictureDimensions(bytes);
      if (w < 8 || h < 8 || Math.max(w, h) > 16384 || w * h > 60000000)
        throw new Error("Dimensions");
      next = await createImageBitmap(new Blob([bytes], { type }), {
        imageOrientation: "from-image",
      });
      if (generation !== ticket || !dialog.open) {
        next.close();
        return;
      }
      ctx.clearRect(0, 0, side, side);
      ctx.drawImage(next, 0, 0, side, side);
      const pixels = ctx.getImageData(0, 0, side, side).data;
      const solidCorners = [
        0,
        side - 1,
        side * side - side,
        side * side - 1,
      ].every((i) => pixels[4 * i + 3] >= 128);
      const list = solidCorners ? [] : frames(next);
      if (!list.length && !visiblePixels(pixels, side, side))
        throw new Error("Empty picture");
      const nextPet = list.length ? petAnimation(next, visiblePixels) : null;
      clearTimeout(cycle);
      source?.close();
      source = next;
      pet = nextPet;
      keep.checked = !!pet;
      pose = 0;
      poses = list;
      $("cutout").checked = false;
      $("cutout").parentElement.hidden = !!list.length;
      round.checked = solidCorners;
      $("studioStart").hidden = true;
      $("editor").hidden = false;
      configure();
      canvas.focus({ preventScroll: true });
      dialog.scrollTop = 0;
    } catch {
      next?.close();
      if (ticket !== generation) return;
      if (source) {
        if (animated()) runPet(mode);
        else paint();
      }
      say(
        t(
          "Pick a valid PNG, WebP or JPEG up to 20 MiB and 60 megapixels.",
          "Elige un PNG, WebP o JPEG válido de hasta 20 MiB y 60 megapíxeles.",
        ),
      );
    } finally {
      if (ticket === generation) input.value = "";
    }
  }
  function commit() {
    if (
      !source ||
      (!animated() &&
        !visiblePixels(ctx.getImageData(0, 0, side, side).data, side, side))
    ) {
      say(
        t(
          "Move the picture back into the frame.",
          "Vuelve a colocar la imagen en el marco.",
        ),
      );
      return;
    }
    const key = Array.from(crypto.getRandomValues(new Uint8Array(6)), (v) =>
      v.toString(16).padStart(2, "0"),
    ).join("");
    // Neither output includes the original filename or image metadata.
    const file = {
      name: "weardots-" + key + ".png",
      url: animated() ? still : canvas.toDataURL("image/png"),
      sheet: animated() ? pet.sheet : null,
      file: animated() ? pet.save() : null,
    };
    dialog.close();
    onPicture(file);
  }
  $("drop").onclick = $("replace").onclick = () => input.click();
  input.onchange = () => load(input.files[0]);
  $("closeStudio").onclick = () => dialog.close();
  dialog.onclose = clear;
  $("accept").onclick = commit;
  $("currentPet").onclick = () => {
    dialog.close();
    onPet();
  };
  document.addEventListener("paste", (e) => {
    if (
      $("guide").open ||
      (e.target instanceof HTMLInputElement && e.target.type !== "range") ||
      e.target instanceof HTMLTextAreaElement
    )
      return;
    const image = Array.from(e.clipboardData?.files || []).find((f) =>
      f.type.startsWith("image/"),
    );
    if (image) {
      e.preventDefault();
      load(image);
    }
  });
  document.addEventListener("dragover", (e) => {
    if (!e.dataTransfer.types.includes("Files") || $("guide").open) return;
    e.preventDefault();
    if (dialog.open) dialog.classList.add("over");
  });
  dialog.addEventListener("dragleave", () => dialog.classList.remove("over"));
  document.addEventListener("drop", (e) => {
    if (!e.dataTransfer.files.length) return;
    e.preventDefault();
    if ($("guide").open) return;
    dialog.classList.remove("over");
    load(e.dataTransfer.files[0]);
  });
  round.onchange = position;
  $("cutout").onchange = () => {
    say();
    paint();
  };
  $("resetCrop").onclick = position;
  $("rotate").onclick = () => {
    turn = (turn + 1) % 4;
    [x, y] = [-y, x];
    paint();
  };
  zoom.oninput = paint;
  $("zoomIn").onclick = () => {
    zoom.stepUp(4);
    paint();
  };
  $("zoomOut").onclick = () => {
    zoom.stepDown(4);
    paint();
  };
  [
    [$("prevPose"), -1],
    [$("nextPose"), 1],
  ].forEach(([b, direction]) => {
    b.onclick = () => {
      pose = (pose + direction + poses.length) % poses.length;
      position();
    };
  });
  canvas.onpointerdown = (e) => {
    if (animated()) return;
    canvas.setPointerCapture(e.pointerId);
    drag = { id: e.pointerId, x, y, cx: e.clientX, cy: e.clientY };
  };
  canvas.onpointermove = (e) => {
    if (animated() || drag?.id !== e.pointerId) return;
    const units = side / canvas.getBoundingClientRect().width;
    x = drag.x + (e.clientX - drag.cx) * units;
    y = drag.y + (e.clientY - drag.cy) * units;
    paint();
  };
  canvas.onlostpointercapture = () => {
    drag = null;
  };
  canvas.onkeydown = (e) => {
    if (animated()) return;
    const change = {
      ArrowLeft: [-1, 0],
      ArrowRight: [1, 0],
      ArrowDown: [0, 1],
      ArrowUp: [0, -1],
    }[e.key];
    if (!change) return;
    e.preventDefault();
    const step = e.shiftKey ? 24 : 4;
    x += change[0] * step;
    y += change[1] * step;
    paint();
  };
  return { show, localize };
}
