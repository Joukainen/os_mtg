// The player's own playmat: any picture they have, as the table they play on. It stays in this browser. The server never gets it, and the opponent sees their own table.
// Uses $, showError and addActionButton from app.js. painted.js puts it in the list of tables.
"use strict";

window.playmat = (() => {
  const PICTURE = "own-playmat", DARK = "own-playmat-dark", TABLE = "own-playmat";
  /** What the browser can keep for a whole site is about five million letters. The picture gets a part of it. */
  const LARGEST = 1_800_000, WIDEST = 1920;
  const root = document.documentElement;
  let picture = null, dark = 35, dialog = null, choose = () => { };
  try {
    picture = localStorage.getItem(PICTURE);
    dark = Number(localStorage.getItem(DARK) ?? 35);
  } catch { }
  if (!picture?.startsWith("data:image/jpeg;base64,")) picture = null;
  if (!(dark >= 0 && dark <= 80)) dark = 35;

  function lay() {
    if (picture) root.style.setProperty("--own-playmat", `url("${picture}")`); else root.style.removeProperty("--own-playmat");
    root.style.setProperty("--own-playmat-shade", `rgb(23 17 14 / ${dark}%)`);
  }

  /** Large photos become as wide as a screen. Drawing them again also leaves out where and when they were taken. */
  async function read(file) {
    const source = await createImageBitmap(file), size = Math.min(1, WIDEST / source.width, 1440 / source.height), canvas = document.createElement("canvas");
    canvas.width = Math.round(source.width * size);
    canvas.height = Math.round(source.height * size);
    const pen = canvas.getContext("2d");
    pen.fillStyle = "#17110e";
    pen.fillRect(0, 0, canvas.width, canvas.height);
    pen.imageSmoothingQuality = "high";
    pen.drawImage(source, 0, 0, canvas.width, canvas.height);
    source.close();
    for (const quality of [.86, .75, .6, .45]) {
      const data = canvas.toDataURL("image/jpeg", quality);
      if (data.length <= LARGEST) return data;
    }
    throw new Error("The picture is too large");
  }

  const keep = (key, value) => { try { if (value === null) localStorage.removeItem(key); else localStorage.setItem(key, value); return true; } catch { return false; } };

  function open() {
    if (!dialog) make();
    draw();
    if (!dialog.open) dialog.showModal();
  }

  let words, preview, slider, remove;
  function make() {
    dialog = document.createElement("dialog");
    dialog.className = "question playmat-dialog";
    dialog.setAttribute("aria-labelledby", "playmat-title");
    const title = Object.assign(document.createElement("h2"), { id: "playmat-title", textContent: "Your playmat" }), file = document.createElement("input"), line = document.createElement("label"), buttons = document.createElement("div");
    words = document.createElement("p");
    words.setAttribute("role", "status");
    preview = Object.assign(document.createElement("div"), { className: "playmat-preview" });
    Object.assign(file, { type: "file", accept: "image/*", hidden: true });
    slider = Object.assign(document.createElement("input"), { type: "range", min: 0, max: 80, step: 5 });
    line.className = "playmat-dark";
    line.append("How dark it lies under the cards", slider);
    dialog.append(title, words, preview, file, line, buttons);
    addActionButton(buttons, "Choose a picture", () => file.click());
    remove = addActionButton(buttons, "Remove it", () => {
      picture = null;
      keep(PICTURE, null);
      lay();
      choose(null);
      draw();
    }, "secondary") || buttons.lastElementChild;
    addActionButton(buttons, "Done", () => dialog.close(), "secondary");
    file.addEventListener("change", async () => {
      const [chosen] = file.files;
      file.value = "";
      if (!chosen) return;
      try { picture = await read(chosen); }
      catch { draw("This picture could not be read. Try a JPG or a PNG."); return; }
      const kept = keep(PICTURE, picture);
      lay();
      choose(TABLE);
      draw(kept ? "" : "You can play on it now, but your browser will not remember it.");
    });
    slider.addEventListener("input", () => {
      dark = Number(slider.value);
      keep(DARK, String(dark));
      lay();
    });
    document.body.append(dialog);
  }

  function draw(problem = "") {
    words.textContent = problem || (picture ? "This is your table now. Only you see it, and the picture stays in this browser." : "Choose any picture, and play on it. Only you see it, and it stays in this browser.");
    preview.hidden = slider.parentElement.hidden = remove.hidden = !picture;
    slider.value = dark;
  }

  lay();
  return { TABLE, exists: () => Boolean(picture), open, /** @param change is told the name of the table, or null when the picture is gone */ initialize(change) { choose = change; $("playmat-open").addEventListener("click", open); } };
})();
