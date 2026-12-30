// Small movements in the painted tables, such as mist and moonlight. Each picture is drawn once, and after that only moved or faded, so that it costs little.
// css/living-table.css hides everything outside a game, when animations are off, and when the computer asks for less motion.

(() => {
  const between = (low, high) => low + Math.random() * (high - low);
  /** Most often near 0, seldom near -1 or 1. */
  const nearMiddle = () => (Math.random() + Math.random() + Math.random()) / 1.5 - 1;

  function picture(className, width, height, paint) {
    const canvas = Object.assign(document.createElement("canvas"), { className, width, height });
    paint(canvas.getContext("2d"), width, height);
    return canvas;
  }

  /** A strip of mist that fits its own end, drawn twice after itself, so that it can glide for ever. */
  function mist(className, thickness, color = "178 201 224") {
    return picture(className, 2048, 160, (brush, width, height) => {
      const half = width / 2;
      for (let cloud = 0; cloud < 46; cloud++) {
        const x = between(0, half), y = height * (.62 + nearMiddle() * .3), long = between(70, 210), flat = between(.1, .2), strength = between(.3, 1) * thickness;
        for (const copy of [-half, 0, half, width]) {
          brush.save();
          brush.translate(x + copy, y);
          brush.scale(1, flat);
          const soft = brush.createRadialGradient(0, 0, 0, 0, 0, long);
          soft.addColorStop(0, `rgb(${color} / ${strength})`);
          soft.addColorStop(.5, `rgb(${color} / ${strength * .4})`);
          soft.addColorStop(1, `rgb(${color} / 0)`);
          brush.fillStyle = soft;
          brush.fillRect(-long, -long, long * 2, long * 2);
          brush.restore();
        }
      }
    });
  }

  /** Moonlight on small waves: short strokes, close together far away, longer and more spread out near the player. */
  function glitter(className, color = "226 236 250") {
    return picture(className, 420, 720, (brush, width, height) => {
      for (let wave = 0; wave < 85; wave++) {
        const near = Math.random() ** 1.6, x = width * (.5 + nearMiddle() * (.2 + near * .24)), y = 6 + near * (height - 12), long = between(5, 13) + near * between(8, 30);
        brush.fillStyle = `rgb(${color} / ${between(.25, .8) * (1 - near * .45)})`;
        brush.beginPath();
        brush.ellipse(x, y, long, .8 + near * 1.5, 0, 0, Math.PI * 2);
        brush.fill();
      }
    });
  }

  /** One soft puff of steam. */
  function puff(className, color = "190 208 222") {
    return picture(className, 96, 96, (brush, width) => {
      for (let part = 0; part < 7; part++) {
        const x = width * (.5 + nearMiddle() * .2), y = width * (.5 + nearMiddle() * .2), size = width * between(.16, .28), soft = brush.createRadialGradient(x, y, 0, x, y, size);
        soft.addColorStop(0, `rgb(${color} / .3)`);
        soft.addColorStop(1, `rgb(${color} / 0)`);
        brush.fillStyle = soft;
        brush.fillRect(0, 0, width, width);
      }
    });
  }

  /** Puts something in the middle of a place in the painting, which is 1672 wide and 941 high. */
  function at(element, x, y, width) {
    element.style.left = `${(x - width / 2) / 16.72}%`;
    element.style.top = `${(y - width / 2) / 9.41}%`;
    element.style.width = `${width / 16.72}%`;
    return element;
  }

  const part = className => Object.assign(document.createElement("div"), { className });

  /** Steam from a chimney with its opening here. The puffs are alike, but each begins at its own time and leans its own way. */
  function steam(x, y, width, place = "", puffs = 5, color) {
    const column = at(part(`living-steam ${place}`), x, y, width);
    for (let number = 0; number < puffs; number++) {
      const one = puff("", color);
      one.style.animationDelay = `${-number * (place ? 16 : 9) / puffs}s`;
      one.style.setProperty("--lean", `${between(-25, 70)}%`);
      column.append(one);
    }
    return column;
  }

  /** The cave of Underground Sea: where the pearl is, how large, and where the water under it begins; and the chimneys. */
  function cave([x, y, across, shore], chimneys) {
    const lights = ["one", "two", "three"].map(name => glitter(`living-glitter pearl ${name}`, "214 188 150"));
    for (const light of lights) { light.style.left = `${x / 16.72 - 10}%`; light.style.top = `${shore / 9.41}%`; }
    return [at(part("living-pearl"), x, y, across * 1.45), ...chimneys.map(place => steam(...place)), ...lights];
  }

  /** Two strips of mist or dust that glide past each other. The css says where. */
  function bank(place, thickness, color) {
    const strips = part(`living-mist ${place}`);
    strips.append(mist("far", thickness, color), mist("near", thickness * .85, color));
    return strips;
  }

  /** Light that grows and fades, such as fire inside a wreck. */
  function glow(x, y, width, color, seconds) {
    const light = at(part("living-glow"), x, y, width);
    light.style.setProperty("--light", color);
    light.style.animationDuration = `${seconds}s`;
    return light;
  }

  /** Fires and lanterns: a light that breathes at each place, and a few sparks over it. */
  function fires(places, sparks = 3) {
    return places.flatMap(([x, y, width]) => {
      const light = at(part("living-pearl lantern"), x, y, width);
      light.style.animationDuration = `${between(2.2, 4.2)}s`;
      light.style.animationDelay = `${-between(0, 4)}s`;
      return [light, ...inTheAir("rising", sparks, [x - width / 8, x + width / 8], y - width / 8, [5, 9], ember)];
    });
  }

  /** Small things in the air. Each has its own beginning between these places, its own way and its own time. */
  function inTheAir(kind, count, [left, right], y, [quick, slow], paint) {
    return Array.from({ length: count }, (_, number) => {
      const one = picture(`living-air ${kind}`, 48, 48, paint), seconds = between(quick, slow);
      one.style.left = `${between(left, right) / 16.72}%`;
      one.style.top = `${y / 9.41}%`;
      one.style.animationDuration = `${seconds}s`;
      one.style.animationDelay = `${-seconds * (number + Math.random()) / count}s`;
      one.style.setProperty("--drift", `${between(4, 20)}cqw`);
      one.style.setProperty("--turn", `${between(-400, 400)}deg`);
      one.style.setProperty("--size", between(.6, 1.15));
      return one;
    });
  }

  function leaf(brush) {
    brush.translate(24, 24);
    brush.fillStyle = ["#b3391f", "#c9531f", "#9c2c1c"][Math.floor(Math.random() * 3)];
    for (let point = 0; point < 5; point++) {
      brush.save();
      brush.rotate((point - 2) * .82);
      brush.beginPath();
      brush.ellipse(0, -10, 4.6, 12 - Math.abs(point - 2) * 1.6, 0, 0, Math.PI * 2);
      brush.fill();
      brush.restore();
    }
    brush.fillRect(-.8, 0, 1.6, 17);
  }

  function feather(brush) {
    brush.translate(24, 24);
    brush.rotate(.7);
    brush.fillStyle = "rgb(255 244 224 / .85)";
    brush.beginPath();
    brush.moveTo(0, -21);
    brush.quadraticCurveTo(9, -6, 2, 14);
    brush.lineTo(-2, 14);
    brush.quadraticCurveTo(-7, -4, 0, -21);
    brush.fill();
    brush.fillStyle = "rgb(190 160 120 / .8)";
    brush.fillRect(-.6, -16, 1.2, 37);
  }

  function snowflake(brush) {
    const soft = brush.createRadialGradient(24, 24, 0, 24, 24, 11);
    soft.addColorStop(0, "rgb(244 248 255 / .95)");
    soft.addColorStop(.4, "rgb(232 240 252 / .6)");
    soft.addColorStop(1, "rgb(232 240 252 / 0)");
    brush.fillStyle = soft;
    brush.fillRect(0, 0, 48, 48);
  }

  function ember(brush) {
    const soft = brush.createRadialGradient(24, 24, 0, 24, 24, 22);
    soft.addColorStop(0, "#ffd98a");
    soft.addColorStop(.2, "#ff8a2e");
    soft.addColorStop(.45, "rgb(255 90 20 / .3)");
    soft.addColorStop(1, "rgb(255 90 20 / 0)");
    brush.fillStyle = soft;
    brush.fillRect(0, 0, 48, 48);
  }

  /** One flash: thin crooked lines from the middle, with a soft light around them. */
  function lightning(name, x, y, width) {
    const flash = at(picture(`living-lightning ${name}`, 180, 180, (brush, size) => {
      const middle = size / 2, soft = brush.createRadialGradient(middle, middle, 0, middle, middle, middle);
      soft.addColorStop(0, "rgb(214 230 255 / .55)");
      soft.addColorStop(1, "rgb(214 230 255 / 0)");
      brush.fillStyle = soft;
      brush.fillRect(0, 0, size, size);
      brush.strokeStyle = "#f4f8ff";
      brush.shadowColor = "#8fb8ff";
      brush.shadowBlur = 7;
      for (let line = 0; line < 4; line++) {
        const way = between(-Math.PI, 0) * 1.1;
        let px = middle + between(-34, 34), py = middle + between(-6, 14);
        brush.lineWidth = between(1, 2);
        brush.beginPath();
        brush.moveTo(px, py);
        for (let bend = 0; bend < 5; bend++) brush.lineTo(px += Math.cos(way) * 11 + between(-7, 7), py += Math.sin(way) * 9 + between(-6, 6));
        brush.stroke();
      }
    }), x, y, width);
    return flash;
  }

  /** Light streaks that run down a waterfall. The picture is drawn twice after itself, so that it can run for ever. */
  function waterfall(x, y, width, height) {
    const frame = part("living-waterfall");
    Object.assign(frame.style, { left: `${(x - width / 2) / 16.72}%`, top: `${(y - height / 2) / 9.41}%`, width: `${width / 16.72}%`, height: `${height / 9.41}%` });
    frame.append(picture("", 124, 400, (brush, across, high) => {
      const half = high / 2;
      for (let streak = 0; streak < 70; streak++) {
        const left = between(0, across), top = between(0, half), long = between(18, 60);
        brush.fillStyle = `rgb(255 255 255 / ${between(.12, .5)})`;
        for (const copy of [-half, 0, half]) { brush.beginPath(); brush.ellipse(left, top + copy, between(.6, 1.6), long / 2, 0, 0, Math.PI * 2); brush.fill(); }
      }
    }));
    return frame;
  }

  /** What moves on each table. The places are in the css, as parts of the painting. */
  const scenes = {
    bayou: () => {
      const bank = document.createElement("div");
      bank.className = "living-mist";
      bank.append(mist("far", .2), mist("near", .17));
      return [bank, glitter("living-glitter one"), glitter("living-glitter two"), glitter("living-glitter three"), ...fires([[425, 319, 90], [219, 629, 100], [1393, 312, 70], [1570, 285, 80], [1453, 737, 110]], 0)];
    },
    "underground-sea": () => [...cave([1397, 340, 178, 610], []), at(part("living-pearl lantern"), 504, 380, 92), at(part("living-pearl lantern"), 255, 356, 78), ...fires([[90, 544, 120]], 0), bank("cavern", .1, "140 168 182")],
    // Feathers from the winged horse, and dust in the evening sun.
    plateau: () => [bank("valley", .09, "240 196 150"), ...inTheAir("falling", 6, [120, 560], 130, [19, 30], feather), ...fires([[454, 527, 110], [1218, 527, 110], [216, 621, 140], [1455, 621, 140]])],
    // Mist between the elves, and red leaves from the trees.
    taiga: () => [bank("forest", .1, "176 188 194"), ...inTheAir("falling", 11, [-40, 1500], -20, [14, 24], leaf), ...fires([[143, 550, 150], [1527, 550, 150]])],
    tundra: () => [...inTheAir("falling", 14, [-60, 1560], -20, [15, 26], snowflake), ...fires([[485, 408, 130], [1188, 404, 130], [280, 512, 170], [1392, 512, 170]])],
    scrubland: () => [bank("dust", .12, "206 186 160"), ...fires([[298, 535, 160], [1374, 535, 160], [642, 450, 170]])],
    savannah: () => fires([[337, 423, 110], [1336, 423, 110]]),
    // Fires beside the floor, the last of the sun, and dust that blows over the desert.
    badlands: () => [glow(1054, 268, 520, "#ff8a3a", 7.3), bank("dust", .1, "196 140 96"), ...fires([[170, 610, 170], [418, 440, 120], [1449, 460, 190]], 4)],
    // The forge, and the eyes of the one who guards the hall.
    "grid-hall": () => [glow(267, 350, 420, "#ff8a3a", 4.1), glow(1391, 116, 80, "#ffb03a", 6.7), glow(952, 354, 150, "#ff8a3a", 5.3), ...fires([[267, 370, 230]], 7)],
    // Smoke from the chimneys, mist between the trees, the lamps in the street, and eyes that open and close.
    "factory-forest": () => [bank("park", .11, "170 186 198"), steam(430, 50, 95, "sea", 8, "58 58 66"), steam(343, 122, 55, "sea", 7, "66 66 74"), steam(826, 104, 50, "sea", 7, "70 70 78"), steam(637, 196, 42, "", 6, "206 210 216"),
      glow(466, 390, 230, "#ff9a4a", 4.7), glow(647, 317, 70, "#ff8a3a", 3.3), glow(1460, 317, 80, "#ffb03a", 9.5), glow(1250, 308, 34, "#ff8a2e", 6.1), ...fires([[970, 258, 170], [1059, 339, 90]], 0)],
    "volcanic-island": () => [glow(1509, 200, 330, "#ff5a1e", 3.1), glow(1509, 160, 200, "#ff7a33", 4.6), steam(1500, 150, 120, "sea", 9, "96 84 84"), steam(1230, 470, 120, "sea", 9, "206 212 214"), steam(90, 330, 120, "sea", 9, "206 202 200"), ...inTheAir("rising", 6, [1470, 1550], 180, [6, 11], ember), ...fires([[152, 597, 130], [1569, 654, 110]], 0)],
    // Lightning around the trident of the sea king, and water that falls.
    "tropical-island": () => [...["one", "two", "three"].map(name => lightning(name, 1260, 180, 130)), waterfall(1512, 250, 50, 240), waterfall(1280, 250, 60, 190), ...fires([[199, 735, 150], [1475, 735, 150]])]
  };

  /* ---- What is told about a table ---- */

  // It is only read by those who open the Inspector, and nothing is heard before somebody asks for it.
  const tales = {
    "underground-sea": { title: "The stone woman", text: "Nobody knows who carved her, or if she was carved at all. When a ship glides past in the dark, she asks the same thing every time: have you seen Joukainen?", sound: "siren" }
  };
  const tale = Object.assign(document.createElement("details"), { id: "table-tale", hidden: true });
  document.getElementById("card-detail").after(tale);
  function tell(scene) {
    const { title, text, sound } = tales[scene] || {};
    tale.hidden = !title;
    tale.open = false;
    tale.replaceChildren();
    if (!title) return;
    const listen = Object.assign(document.createElement("button"), { type: "button", className: "decision-button secondary", textContent: "Listen" });
    listen.addEventListener("click", () => {
      if (window.sounds.on()) window.sounds.tale(sound);
      else listen.textContent = "The sound is off";
    });
    tale.append(Object.assign(document.createElement("summary"), { textContent: title }), Object.assign(document.createElement("p"), { textContent: text }), listen);
  }

  const table = document.createElement("div"), painting = document.createElement("div");
  table.id = "living-table";
  table.setAttribute("aria-hidden", "true");
  table.append(painting);
  document.body.prepend(table);

  function show() {
    const scene = document.documentElement.dataset.table || "";
    if (painting.dataset.scene === scene) return;
    painting.dataset.scene = scene;
    painting.replaceChildren(...(scenes[scene]?.() || []));
    tell(scene);
  }
  new MutationObserver(show).observe(document.documentElement, { attributeFilter: ["data-table"] });
  show();
})();
