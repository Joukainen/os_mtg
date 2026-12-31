// The fire around the player whose turn it is. The burning ring of the logo lies below, from css/seats.css, and living flames run up along it here.
// It grows when a player is about to run out of time. The flames are drawn about thirty times a second, and only while something burns. Uses motionOff from painted.js.

window.turnFire = (() => {
  // The picture is half as large again as the ring, so that the flames have room. The middle of the ring is not quite in the middle of its picture.
  const RING = 220, EDGE = RING / 4, SIZE = RING + 2 * EDGE, MIDDLE = { x: EDGE + RING * .495, y: EDGE + RING * .55 }, RADIUS = RING * .412, PAUSE = 31;
  const COLORS = [["#ffc13d", "#ff8a14"], ["#ff9f22", "#f8640e"], ["#fb7514", "#dc3d08"], ["#d63c08", "#8f1c04"]];
  let tongues;

  /** A flame that points upwards: round and light below, and thin above. */
  function makeTongue([light, dark]) {
    const tongue = Object.assign(document.createElement("canvas"), { width: 32, height: 80 }), pen = tongue.getContext("2d"), color = pen.createLinearGradient(0, 80, 0, 0);
    color.addColorStop(0, `${light}00`);
    color.addColorStop(.3, `${light}b3`);
    color.addColorStop(.45, light);
    color.addColorStop(.7, `${dark}cc`);
    color.addColorStop(1, `${dark}00`);
    pen.filter = "blur(2.5px)";
    pen.fillStyle = color;
    pen.beginPath();
    pen.moveTo(17, 2);
    pen.bezierCurveTo(18, 26, 28, 40, 27, 58);
    pen.bezierCurveTo(26, 82, 6, 82, 5, 58);
    pen.bezierCurveTo(4, 42, 15, 30, 17, 2);
    pen.fill();
    return tongue;
  }

  /** A flame begins on the ring. It follows the ring upwards, and leaves it where the ring bends away. */
  function kindle(heat) {
    const angle = Math.random() * 2 * Math.PI, out = { x: Math.cos(angle), y: Math.sin(angle) }, below = Math.max(0, out.y), speed = (26 + Math.random() * 38) * (1 + heat * .9);
    return {
      x: MIDDLE.x + out.x * RADIUS, y: MIDDLE.y + out.y * RADIUS, age: 0, life: (.3 + Math.random() * .5) * (1 + heat * .4), size: (6 + Math.random() * 7) * (1 + heat * .7), sway: Math.random() * 6,
      right: (below * out.x + out.x * .3) * speed, down: (-1 + below * out.y + below * .3) * speed
    };
  }

  function on(ring) {
    const canvas = Object.assign(document.createElement("canvas"), { width: SIZE, height: SIZE }), pen = canvas.getContext("2d");
    let flames = [], last = 0, burning = false, heat = 0;
    ring.append(canvas);

    function burn(now) {
      if (!burning) return;
      requestAnimationFrame(burn);
      if (now - last < PAUSE) return;
      const passed = Math.min(.06, (now - last) / 1000);
      last = now;
      let more = passed * (110 + heat * 260);
      while (Math.random() < more--) flames.push(kindle(heat));
      flames = flames.filter(flame => (flame.age += passed) < flame.life);
      pen.setTransform(1, 0, 0, 1, 0, 0);
      pen.clearRect(0, 0, SIZE, SIZE);
      for (const flame of flames) {
        const spent = flame.age / flame.life, wide = flame.size * (1 - spent * .6), tall = flame.size * (2.5 + heat * .5) * (1 - spent * .35), sway = Math.sin(flame.age * 12 + flame.sway) * .28;
        flame.x += flame.right * passed;
        flame.y += flame.down * passed;
        const turned = Math.atan2(flame.right, -flame.down) + sway;
        pen.setTransform(Math.cos(turned), Math.sin(turned), -Math.sin(turned), Math.cos(turned), flame.x, flame.y);
        pen.globalAlpha = Math.min(1, flame.age * 12) * Math.min(1, (1 - spent) * 1.8) * .85;
        pen.drawImage(tongues[Math.min(COLORS.length - 1, Math.floor(spent * COLORS.length))], -wide / 2, -tall * .75, wide, tall);
      }
    }

    /** @param lit whether there is a fire at all; heat is from 0 to 1, where 1 is a player with no time left */
    return (lit, hotter = 0) => {
      const should = lit && !motionOff();
      heat = hotter;
      if (should === burning) return;
      burning = should;
      if (!burning) { flames = []; pen.setTransform(1, 0, 0, 1, 0, 0); pen.clearRect(0, 0, SIZE, SIZE); return; }
      tongues ??= COLORS.map(makeTongue);
      last = performance.now();
      requestAnimationFrame(burn);
    };
  }

  return { on };
})();
