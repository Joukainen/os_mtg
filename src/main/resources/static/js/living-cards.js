
// Paintings that move a little: smoke that curls, eyes that glow, and now and then Atog that takes a bite of an artifact or Black Vise that puts needles in its doll.
// The paint itself is bent by a small shader, and light is added where the painting already has light. The painting lies still under it, and is seen when this cannot run.
// Only what both players see decides what happens, so both see the same. Uses state, $, motionOff and middleOf from the other files.

window.livingCards = (() => {
  const MOVES = 8, FLOWS = 4, GLOWS = 8, SLOW = 14;
  /** A phone should use little power and memory: there the cards lie still until something happens, the pictures are smaller, and everything is put away afterwards. */
  const PHONE = matchMedia("(pointer: coarse)").matches, WIDEST = PHONE ? 360 : 720, KEPT = PHONE ? 512 : 1024;
  /** How often something happens, from 0 to 1. */
  const CHANCE = { bite: 1 / 3, needles: 1 / 5 };
  /** When the artifact should be in the mouth, how long the whole bite takes, how long there is between two needles, and how long they stay in the doll. In seconds. */
  const BITE = { arrives: .34, takes: 2.9 }, NEEDLE = { apart: .62, stay: 5, fade: .8 };
  const HOT = [1, .55, .2], PURPLE = [.75, .3, 1], RED = [1, .2, .08];
  /** Where each needle goes into the doll, and how it leans. */
  const NEEDLES = [[.555, .845, -.45], [.655, .835, .35], [.615, .8, -.12], [.525, .9, -.3], [.6, .86, .15], [.645, .735, .5]];

  const flicker = (time, seed) => .5 + .25 * Math.sin(time * 7.3 + seed * 5.1) + .15 * Math.sin(time * 13.7 + seed * 9.7) + .1 * Math.sin(time * 23.1 + seed * 3.3);
  const swell = (time, every, start = 0) => .5 + .5 * Math.sin((time / every + start) * 2 * Math.PI);
  const chance = number => { const part = Math.sin(number * 91.7) * 4375.5; return part - Math.floor(part); };
  /** A value that goes softly from one point in time to the next. */
  function along(time, points) {
    if (time <= points[0][0]) return points[0][1];
    for (let i = 1; i < points.length; i++) if (time < points[i][0]) {
      const [start, from] = points[i - 1], [end, to] = points[i], part = (time - start) / (end - start);
      return from + (to - from) * part * part * (3 - 2 * part);
    }
    return points.at(-1)[1];
  }

  // Everything is placed as a part of the painting, from its upper left corner.
  // moves: a place, how far around it, and how much the paint is pushed. flows: a place, how far around it, the way it streams, how fine and how strong. glows: a place, how large, how strong, and the colour.
  const LIFE = {
    // It opens its mouth, bites, chews twice, and then it looks at the player.
    Atog(time, act) {
      const since = act ? act.age : -1, jaw = along(since, [[0, 0], [.28, -.75], [.4, 1], [.55, .85], [.72, .1], [.86, .85], [1.02, .2], [1.16, .8], [1.4, 0]]), look = along(since, [[1.45, 0], [1.6, 1], [2.5, 1], [2.7, 0]]);
      return {
        moves: [[.6, .25, .25, .21, 0, .034 * jaw], [.535, .475, .13, .09, 0, -.04 * jaw], [.68, .5, .2, .22, -.012 * jaw, -.034 * jaw], [.531, .271, .03, .045, -.014 * look, 0], [.668, .268, .026, .04, -.012 * look, 0], [.52, .74, .2, .16, 0, Math.sin(time * 1.7) * .004]],
        flows: [[.12, .4, .2, .4, 0, -.12, 3, .012]], glows: [[.68, .4, .12, .35 * flicker(time, 1) + (since > .36 && since < 1.3 ? 1.1 * Math.max(0, jaw) : 0), HOT]]
      };
    },
    // The hand goes down once for each needle, and the doll twitches.
    "Black Vise"(time, act) {
      let hand = 0, twitch = 0;
      for (let i = 0; act && i < act.count; i++) {
        const since = act.age - i * NEEDLE.apart;
        if (since > 0 && since < .6) hand = along(since, [[0, 0], [.16, -.55], [.27, 1], [.36, .9], [.58, 0]]);
        if (since > .25 && since < .62) twitch = Math.sin((since - .25) * 62) * Math.exp(-(since - .25) * 9);
      }
      return {
        moves: [[.475, .62, .17, .24, .022 * hand, .034 * hand], [.6, .83, .16, .17, .013 * twitch, .004 * twitch], [.635, .685, .075, .12, .018 * twitch, -.006 * twitch], [.46, .25, .2, .25, .003 * Math.sin(time * 1.1) + .004 * hand, .006 * hand]],
        flows: [], glows: [[.45, .27, .17, .4 * flicker(time * .6, 3) - .1, HOT], [.57, .775, .06, 1.6 * Math.abs(twitch) + .15, RED], [.57, .7, .2, .35 * flicker(time * .6, 3) - .15, HOT]]
      };
    },
    "Shivan Dragon": time => ({
      moves: [[.42, .75, .2, .2, 0, Math.sin(time * 1.5) * .005], [.8, .86, .13, .12, 0, .01 * swell(time, 4)]], flows: [[.95, .66, .14, .3, .02, -.45, 7, .035], [.22, .12, .2, .13, -.5, .05, 5, .022]],
      glows: [[.785, .7, .13, .15 + .75 * swell(time, 4) * (.8 + .3 * flicker(time, 2)), HOT], [.772, .592, .035, .3 + .9 * swell(time, 4, .1), HOT], [.5, .7, .22, .5 * swell(time, 4, -.1) - .12, RED], [.93, .96, .16, .5 * flicker(time * .5, 4), RED], [.03, .55, .07, .6 * flicker(time, 6), HOT]]
    }),
    "Dark Ritual": time => ({
      moves: [[.42, .38, .07, .16, .004 * Math.sin(time * 1.3), -.008 * swell(time, 5)], [.12, .38, .08, .16, -.004 * Math.sin(time * 1.3), -.008 * swell(time, 5)]], flows: [[.52, .33, .26, .42, 0, -.55, 5, .05], [.55, .66, .14, .16, 0, -1.3, 9, .035]],
      glows: [[.55, .66, .17, .2 + .6 * flicker(time * .7, 1), PURPLE], [.5, .25, .25, .35 * swell(time, 5), PURPLE], ...[[.38, .862], [.414, .92], [.663, .888], [.7, .825], [.731, .904], [.975, .786]].map(([x, y], i) => [x, y, .05, 1.3 * flicker(time, i) - .45, HOT])]
    }),
    "Juzám Djinn": time => ({
      moves: [[.5, .5, .3, .3, 0, -.006 * swell(time, 3.6)]], flows: [[.53, .08, .2, .14, 0, -.5, 6, .04], [.12, .36, .1, .24, .1, -.25, 4, .025], [.86, .32, .13, .24, -.1, -.25, 4, .025], [.2, .32, .12, .12, 0, -.4, 6, .02]],
      glows: [[.472, .242, .045, .2 + 1.3 * swell(time, 3.6), RED], [.533, .237, .045, .2 + 1.3 * swell(time, 3.6), RED], ...[[.11, .72, 3], [.92, .71, 8]].map(([x, y, seed]) => [x, y, .14, 3 * Math.max(0, flicker(time * 1.3, seed) - .5) - .15, HOT])]
    }),
    "Library of Alexandria": time => ({
      moves: [], flows: [[.18, .93, .32, .13, .25, 0, 14, .014], [.6, .97, .3, .06, .25, 0, 14, .012]],
      glows: [[.41, .31, .09, .9 * flicker(time * .35, 1) - .3, HOT], [.6, .24, .12, .7 * flicker(time * .3, 2) - .2, HOT], [.8, .22, .1, .7 * flicker(time * .27, 3) - .2, HOT], [.17, .695, .05, 1.3 * flicker(time * .8, 4) - .3, HOT],
        [.31, .79, .05, 1.3 * flicker(time * .8, 5) - .3, HOT], [.77, .885, .05, 1.3 * flicker(time * .8, 6) - .3, HOT], [.68, .47, .06, 1.2 * flicker(time * .6, 7) - .3, HOT], [.9, .76, .13, .7 * flicker(time * .4, 8) - .2, HOT]]
    })
  };

  const CORNERS = "attribute vec2 corner; varying vec2 place; void main() { place = vec2(corner.x * .5 + .5, .5 - corner.y * .5); gl_Position = vec4(corner, 0, 1); }";
  const PAINT = `precision highp float; varying vec2 place; uniform sampler2D art; uniform float time;
    uniform vec4 moveAt[${MOVES}]; uniform vec2 moveBy[${MOVES}]; uniform vec4 flowAt[${FLOWS}]; uniform vec4 flowBy[${FLOWS}]; uniform vec4 glowAt[${GLOWS}]; uniform vec3 glowIn[${GLOWS}];
    float any(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
    float cloud(vec2 p) { vec2 i = floor(p), f = fract(p); f = f * f * (3. - 2. * f); return mix(mix(any(i), any(i + vec2(1, 0)), f.x), mix(any(i + vec2(0, 1)), any(i + vec2(1, 1)), f.x), f.y); }
    float near(vec4 area) { return 1. - smoothstep(.25, 1., length((place - area.xy) / area.zw)); }
    void main() {
      vec2 from = place;
      for (int i = 0; i < ${MOVES}; i++) if (moveAt[i].z > 0.) from -= moveBy[i] * near(moveAt[i]);
      for (int i = 0; i < ${FLOWS}; i++) if (flowAt[i].z > 0.) {
        vec2 p = place * flowBy[i].z - flowBy[i].xy * time;
        from += (vec2(cloud(p), cloud(p + 37.)) - .5 + .5 * (vec2(cloud(p * 2.1), cloud(p * 2.1 + 11.)) - .5)) * flowBy[i].w * near(flowAt[i]);
      }
      vec3 paint = texture2D(art, clamp(from, .001, .999), -.6).rgb;
      for (int i = 0; i < ${GLOWS}; i++) if (glowAt[i].z > 0.) {
        vec2 away = (place - glowAt[i].xy) * vec2(1.42, 1.) / glowAt[i].z;
        float light = exp(-dot(away, away) * 2.5);
        paint += paint * glowIn[i] * glowAt[i].w * light + glowIn[i] * max(glowAt[i].w, 0.) * light * .06;
      }
      gl_FragColor = vec4(paint, 1.);
    }`;

  const names = new WeakMap(), alive = new Map(), paintings = new Map(), acts = new Map();
  let gl = null, sheet = null, spots = {}, broken = false, timer = 0, frame = 0, spent = 0, eating = null, hungry = null;

  function start() {
    sheet = Object.assign(document.createElement("canvas"), { width: WIDEST, height: WIDEST });
    gl = sheet.getContext("webgl", { preserveDrawingBuffer: true, antialias: false, depth: false });
    if (!gl) throw new Error("This browser cannot bend the paintings.");
    sheet.addEventListener("webglcontextlost", stop);
    const program = gl.createProgram();
    for (const [kind, source] of [[gl.VERTEX_SHADER, CORNERS], [gl.FRAGMENT_SHADER, PAINT]]) {
      const shader = gl.createShader(kind);
      gl.shaderSource(shader, source);
      gl.compileShader(shader);
      gl.attachShader(program, shader);
    }
    gl.linkProgram(program);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error("The paintings cannot be bent here.");
    gl.useProgram(program);
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
    const corner = gl.getAttribLocation(program, "corner");
    gl.enableVertexAttribArray(corner);
    gl.vertexAttribPointer(corner, 2, gl.FLOAT, false, 0, 0);
    for (const name of ["time", "moveAt", "moveBy", "flowAt", "flowBy", "glowAt", "glowIn"]) spots[name] = gl.getUniformLocation(program, name);
  }

  /** Something here does not work in this browser, or takes too long. The paintings lie still for the rest of the visit. */
  function stop() {
    broken = true;
    for (const element of [...alive.keys()]) still(element);
  }

  function still(element) {
    alive.get(element)?.canvas?.remove();
    alive.delete(element);
  }

  /** Puts away everything that takes memory. It is made again the next time something happens. */
  function sleep() {
    for (const [element, card] of alive) {
      card.canvas?.remove();
      card.canvas = null;
      delete element.dataset.living;
    }
    if (!gl) return;
    sheet.removeEventListener("webglcontextlost", stop);
    gl.getExtension("WEBGL_lose_context")?.loseContext();
    gl = sheet = null;
    paintings.clear();
  }

  /** Whether this card moves now. On a phone, only the one that something happens to. */
  const awake = element => !PHONE || acts.has(element.dataset.cardId);

  /** The painting of a card, fetched once. It is kept in a size where small cards do not shimmer. */
  function paintingOf(name) {
    if (!paintings.has(name)) {
      const image = new Image(), painting = { ready: false };
      paintings.set(name, painting);
      image.src = `/img/cards/${paintedCards[name][0]}.jpg`;
      image.decode().then(() => {
        if (broken || paintings.get(name) !== painting) return;
        const canvas = Object.assign(document.createElement("canvas"), { width: KEPT, height: KEPT / 2 }), pen = canvas.getContext("2d");
        pen.imageSmoothingQuality = "high";
        pen.drawImage(image, 0, 0, KEPT, KEPT / 2);
        painting.texture = gl.createTexture();
        gl.bindTexture(gl.TEXTURE_2D, painting.texture);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, canvas);
        gl.generateMipmap(gl.TEXTURE_2D);
        for (const [what, how] of [[gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE], [gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR]]) gl.texParameteri(gl.TEXTURE_2D, what, how);
        painting.shape = image.naturalWidth / image.naturalHeight;
        painting.ready = true;
      }).catch(() => {});
    }
    return paintings.get(name);
  }

  const list = (rows, count, size) => { const all = new Float32Array(count * size); all.set(rows.flat().slice(0, all.length)); return all; };

  /** Paints a card on the sheet, in its lower left corner. */
  function paint(name, painting, width, height, time, act) {
    const life = LIFE[name](time, act);
    gl.viewport(0, 0, width, height);
    gl.bindTexture(gl.TEXTURE_2D, painting.texture);
    // The noise is not good at large numbers, so it begins again now and then.
    gl.uniform1f(spots.time, time % 900);
    gl.uniform4fv(spots.moveAt, list(life.moves.map(move => move.slice(0, 4)), MOVES, 4));
    gl.uniform2fv(spots.moveBy, list(life.moves.map(move => move.slice(4)), MOVES, 2));
    gl.uniform4fv(spots.flowAt, list(life.flows.map(flow => flow.slice(0, 4)), FLOWS, 4));
    gl.uniform4fv(spots.flowBy, list(life.flows.map(flow => flow.slice(4)), FLOWS, 4));
    gl.uniform4fv(spots.glowAt, list(life.glows.map(glow => glow.slice(0, 4)), GLOWS, 4));
    gl.uniform3fv(spots.glowIn, list(life.glows.map(glow => glow[4]), GLOWS, 3));
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
  }

  /** What flies when it bites: sparks, and crumbs that fall. */
  function drawCrumbs(pen, width, height, age) {
    for (const [at, many] of [[.38, 34], [.84, 14], [1.14, 10]]) for (let i = 0; i < many; i++) {
      const since = age - at, life = .35 + chance(i + at * 50) * .5;
      if (since < 0 || since > life) continue;
      const crumb = i % 4 === 0, way = chance(i * 3 + at) * 2.3 - 1.1, speed = (crumb ? .18 : .5) * (.4 + chance(i * 7 + at));
      const x = (.665 + Math.cos(way) * speed * since) * width, y = (.42 + Math.sin(way) * speed * since * 1.4 + (crumb ? 1.6 : .5) * since * since) * height;
      pen.globalAlpha = 1 - since / life;
      pen.globalCompositeOperation = crumb ? "source-over" : "lighter";
      if (crumb) { pen.fillStyle = "#7fb3a4"; pen.fillRect(x, y, width * .012, width * .009); continue; }
      pen.strokeStyle = i % 3 ? "#ff9a33" : "#ffe08a";
      pen.lineWidth = width * .004;
      pen.beginPath();
      pen.moveTo(x, y);
      pen.lineTo(x - Math.cos(way) * width * .03, y - Math.sin(way) * width * .03);
      pen.stroke();
    }
    pen.globalAlpha = 1;
    pen.globalCompositeOperation = "source-over";
  }

  /** One needle for each damage. They stay in the doll for a while. */
  function drawNeedles(pen, width, height, act) {
    const leaves = Math.min(1, Math.max(0, act.takes - act.age) / NEEDLE.fade);
    pen.lineCap = "round";
    for (let i = 0; i < act.count; i++) {
      const since = act.age - i * NEEDLE.apart - .2;
      if (since < 0) break;
      const [atX, atY, leans] = NEEDLES[i], tall = .144 * height, away = (1 - Math.min(1, since / .08)) * .09 * height, lean = leans + (since < .5 ? Math.sin(since * 60) * Math.exp(-since * 8) * .12 : 0);
      const x = atX * width + Math.sin(lean) * away, y = atY * height - Math.cos(lean) * away, topX = x + Math.sin(lean) * tall, topY = y - Math.cos(lean) * tall, round = width * .0095;
      pen.globalAlpha = Math.min(1, since / .05) * leaves;
      for (const [color, thick, aside] of [["#1a1410aa", .0065, .004], ["#d8d2c4", .0042, 0]]) {
        pen.strokeStyle = color;
        pen.lineWidth = width * thick;
        pen.beginPath();
        pen.moveTo(x + width * aside, y);
        pen.lineTo(topX + width * aside, topY);
        pen.stroke();
      }
      const head = pen.createRadialGradient(topX - round * .3, topY - round * .3, 0, topX, topY, round);
      head.addColorStop(0, "#fff");
      head.addColorStop(.5, "#b9c3c6");
      head.addColorStop(1, "#4d5254");
      pen.fillStyle = head;
      pen.beginPath();
      pen.arc(topX, topY, round, 0, 7);
      pen.fill();
    }
    pen.globalAlpha = 1;
  }

  /** The cards that can be seen now, each with the size of its painting. It is painted twice as large as it is shown, so that it is as sharp as when it lies still. */
  function seen() {
    const found = [];
    for (const [element, card] of alive) {
      if (!element.isConnected) { still(element); continue; }
      if (!awake(element)) continue;
      const art = element.querySelector(".card-art"), high = art?.clientHeight, wide = art?.clientWidth, painting = paintingOf(card.name);
      if (!high || !wide || !painting.ready) continue;
      const sharp = 2 * Math.max(1, (devicePixelRatio || 1) / 1.5) * (art.currentCSSZoom || 1), width = Math.min(WIDEST, Math.round(Math.max(high * painting.shape, wide) * sharp));
      found.push({ element, card, art, painting, width, height: Math.round(width / painting.shape), act: acts.get(element.dataset.cardId) });
    }
    return found;
  }

  function draw() {
    frame = 0;
    if (broken || motionOff() || !document.documentElement.dataset.table) { for (const element of alive.keys()) still(element); return; }
    const now = performance.now(), time = now / 1000;
    for (const [id, act] of acts) {
      act.age = (now - act.started) / 1000;
      if (act.age > act.takes) acts.delete(id);
    }
    if (PHONE && !acts.size) return sleep();
    const cards = seen();
    // Equal cards that only breathe look the same, so they are painted once. The largest comes first.
    cards.sort((one, two) => one.card.name.localeCompare(two.card.name) || Boolean(two.act) - Boolean(one.act) || two.width - one.width);
    let last = null;
    for (const { element, card, art, painting, width, height, act } of cards) {
      if (act || last?.name !== card.name || last.act) { paint(card.name, painting, width, height, time, act); last = { name: card.name, act, width, height }; }
      if (!card.canvas) card.canvas = Object.assign(document.createElement("canvas"), { className: "living-paint" });
      if (card.canvas.parentNode !== art) art.append(card.canvas);
      if (card.canvas.width !== width || card.canvas.height !== height) Object.assign(card.canvas, { width, height });
      const pen = card.canvas.getContext("2d");
      pen.drawImage(sheet, 0, WIDEST - last.height, last.width, last.height, 0, 0, width, height);
      if (act?.kind === "bite") drawCrumbs(pen, width, height, act.age);
      if (act?.kind === "needles") drawNeedles(pen, width, height, act);
      element.dataset.living = act?.kind || "still";
    }
    // A slow machine should use its strength on the game.
    if (cards.length) spent += (performance.now() - now - spent) * .05;
    if (spent > SLOW) stop();
    else plan();
  }

  /** The next picture. Smooth while something happens, and fewer pictures while the cards only breathe. */
  function plan() {
    clearTimeout(timer);
    if (broken || !alive.size || PHONE && !acts.size) return;
    timer = setTimeout(() => { frame ||= requestAnimationFrame(draw); }, PHONE ? 30 : acts.size ? 16 : 40);
  }

  /** Called each time a card is drawn, with what it is now. */
  function card(element, name) {
    const known = names.get(element);
    if (known === name && (alive.has(element) || !Object.hasOwn(LIFE, name))) return;
    names.set(element, name);
    still(element);
    if (broken || !Object.hasOwn(LIFE, name) || !document.documentElement.dataset.table || motionOff()) return;
    alive.set(element, { name, canvas: null });
    if (!frame) wake();
  }

  /** Makes ready what is needed to paint, the first time and after a sleep. */
  function wake() {
    if (broken || PHONE && !acts.size) return;
    try { if (!gl) start(); } catch { stop(); return; }
    plan();
  }

  /** The same throw of the dice for both players: it comes from the game and the cards, and not from this browser. From 0 to 1. */
  function throwDice(...parts) {
    let number = 2166136261;
    for (const letter of parts.join("|")) number = Math.imul(number ^ letter.charCodeAt(0), 16777619);
    number = Math.imul(number ^ number >>> 15, 2246822507);
    number = Math.imul(number ^ number >>> 13, 3266489909);
    return ((number ^ number >>> 16) >>> 0) / 4294967296;
  }

  function begin(id, act, delay) { acts.set(id, { ...act, age: -delay, started: performance.now() + delay * 1000 }); wake(); }

  /** Called with what has just happened on the table, before it is shown. */
  function happened(events, view, previous) {
    eating = null;
    if (broken || motionOff()) return;
    const cards = previous.players.flatMap(player => player.battlefield || []), nameOf = id => cards.find(item => item.id === id)?.name;
    // With several artifacts to choose from, the choice comes right after the ability. Nothing else can happen between them.
    const used = events.find(event => event.type === "ABILITY_ACTIVATED" && nameOf(event.cardId) === "Atog")?.cardId, atog = used || hungry;
    // The artifact is all that leaves the table with the ability or with that choice.
    const food = atog && events.find(event => event.type === "CARD_MOVED" && event.from === "BATTLEFIELD" && /\bArtifact\b/.test(cards.find(item => item.id === event.cardId)?.typeLine || ""))?.cardId;
    hungry = used && !food ? used : null;
    if (food && atog !== food && throwDice(view.gameId, view.turn, atog, food) < CHANCE.bite) {
      eating = { atog, food };
      begin(atog, { kind: "bite", takes: BITE.takes }, Math.max(0, pace(260) / 1000 - BITE.arrives));
    }
    for (const event of events) {
      if (event.type !== "DAMAGE_DEALT" || !event.amount || nameOf(event.cardId) !== "Black Vise" || throwDice(view.gameId, view.turn, event.cardId) >= CHANCE.needles) continue;
      const count = Math.min(NEEDLES.length, event.amount);
      begin(event.cardId, { kind: "needles", count, takes: count * NEEDLE.apart + NEEDLE.stay }, .1);
    }
  }

  /** Where a card that leaves the table goes when it is eaten, or null. The mouth is a little to the right in the painting. */
  function mouthFor(id) {
    const element = eating?.food === id && state.cards.get(eating.atog);
    if (!element?.isConnected) return null;
    const middle = middleOf(element), upright = !element.classList.contains("tapped");
    return upright ? { ...middle, x: middle.x + element.offsetWidth * .18, y: middle.y - element.offsetHeight * .08 } : middle;
  }

  return { card, happened, mouthFor };
})();
