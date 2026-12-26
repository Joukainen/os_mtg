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
  function mist(className, thickness) {
    return picture(className, 2048, 160, (brush, width, height) => {
      const half = width / 2;
      for (let cloud = 0; cloud < 46; cloud++) {
        const x = between(0, half), y = height * (.62 + nearMiddle() * .3), long = between(70, 210), flat = between(.1, .2), strength = between(.3, 1) * thickness;
        for (const copy of [-half, 0, half, width]) {
          brush.save();
          brush.translate(x + copy, y);
          brush.scale(1, flat);
          const soft = brush.createRadialGradient(0, 0, 0, 0, 0, long);
          soft.addColorStop(0, `rgb(178 201 224 / ${strength})`);
          soft.addColorStop(.5, `rgb(178 201 224 / ${strength * .4})`);
          soft.addColorStop(1, "rgb(178 201 224 / 0)");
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
  function puff(className) {
    return picture(className, 96, 96, (brush, width) => {
      for (let part = 0; part < 7; part++) {
        const x = width * (.5 + nearMiddle() * .2), y = width * (.5 + nearMiddle() * .2), size = width * between(.16, .28), soft = brush.createRadialGradient(x, y, 0, x, y, size);
        soft.addColorStop(0, "rgb(190 208 222 / .3)");
        soft.addColorStop(1, "rgb(190 208 222 / 0)");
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
  function steam(x, y, width) {
    const column = at(part("living-steam"), x, y, width), puffs = 5;
    for (let number = 0; number < puffs; number++) {
      const one = puff("");
      one.style.animationDelay = `${-number * 9 / puffs}s`;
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

  /** What moves on each table. The places are in the css, as parts of the painting. */
  const scenes = {
    bayou: () => {
      const bank = document.createElement("div");
      bank.className = "living-mist";
      bank.append(mist("far", .2), mist("near", .17));
      return [bank, glitter("living-glitter one"), glitter("living-glitter two"), glitter("living-glitter three")];
    },
    "underground-sea": () => cave([1200, 120, 240, 566], [[125, 358, 60], [210, 446, 54], [1590, 440, 60], [1485, 516, 50]])
  };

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
  }
  new MutationObserver(show).observe(document.documentElement, { attributeFilter: ["data-table"] });
  show();
})();
