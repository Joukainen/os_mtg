/*
 * The sounds of the game. They are made here from tones and noise, so there are no recordings and nobody else's rights. Only the voice that tells of a
 * challenge is a recording: it is the owner, Joukainen, who has said yes to it.
 * The same thing always sounds the same, so that a player learns to know it without looking.
 */
window.sounds = (() => {
  let context = null, volume = 60;
  try { volume = Math.min(100, Math.max(0, Number(localStorage.getItem("sound") ?? 60))) || 0; } catch { }

  /** Something that goes quickly up to its loudest and then dies away. */
  function fading(audio, peak, start, rise, end) {
    const gain = audio.createGain();
    gain.gain.setValueAtTime(.0001, start);
    gain.gain.exponentialRampToValueAtTime(peak, start + rise);
    gain.gain.exponentialRampToValueAtTime(.0001, end);
    return gain;
  }

  function tone(audio, out, type, from, to, peak, start, rise, end) {
    const source = audio.createOscillator();
    source.type = type;
    source.frequency.setValueAtTime(from, start);
    source.frequency.exponentialRampToValueAtTime(to, end);
    source.connect(fading(audio, peak, start, rise, end)).connect(out);
    source.start(start);
    source.stop(end);
  }

  function noise(audio, seconds, falling = false) {
    const buffer = audio.createBuffer(falling ? 2 : 1, audio.sampleRate * seconds, audio.sampleRate);
    for (let channel = 0; channel < buffer.numberOfChannels; channel++) {
      const data = buffer.getChannelData(channel);
      for (let i = 0; i < data.length; i++) data[i] = (Math.random() * 2 - 1) * (falling ? (1 - i / data.length) ** 3 : 1);
    }
    return buffer;
  }

  function rush(audio, out, low, high, peak, start, rise, end) {
    const source = audio.createBufferSource(), filter = audio.createBiquadFilter();
    source.buffer = noise(audio, end - start);
    filter.type = "bandpass";
    filter.Q.value = 1.4;
    filter.frequency.setValueAtTime(low, start);
    filter.frequency.exponentialRampToValueAtTime(high, start + rise);
    filter.frequency.exponentialRampToValueAtTime(low * 1.5, end);
    source.connect(filter).connect(fading(audio, peak, start, rise, end)).connect(out);
    source.start(start);
  }

  /** A room for the sound to die away in. */
  function room(audio, out, seconds, amount) {
    const input = audio.createGain(), echo = audio.createConvolver(), wet = audio.createGain();
    echo.buffer = noise(audio, seconds, true);
    wet.gain.value = amount;
    input.connect(out);
    input.connect(echo).connect(wet).connect(out);
    return input;
  }

  const made = {
    /** The rustle of cards falling into each other, twice. */
    shuffle(audio, out, start) {
      for (const half of [0, .48]) for (let i = 0; i < 14; i++) rush(audio, out, 1500 + i * 60, 3400, .28, start + .22 + half + i * .019, .003, start + .25 + half + i * .019);
    },
    /** Cards that are taken in a draft fly through the air, one after the other, to the right for the player and to the left for the opponent. */
    swoosh(audio, out, start, { cards = 1, mine = true } = {}) {
      const hall = room(audio, out, .6, .16), pitch = mine ? 1 : .72;
      for (let i = 0; i < cards; i++) {
        const time = start + i * .075, higher = pitch * (1 + i * .16), side = audio.createStereoPanner();
        side.pan.setValueAtTime(0, time);
        side.pan.linearRampToValueAtTime(mine ? .65 : -.65, time + .34);
        side.connect(hall);
        rush(audio, side, 420 * higher, 3100 * higher, .75, time, .17, time + .38);
        rush(audio, side, 900 * higher, 5200 * higher, .22, time + .03, .15, time + .3);
        // The card lands on the pile.
        rush(audio, side, 1500 * pitch, 2300 * pitch, .3, time + .36, .003, time + .41);
        tone(audio, side, "triangle", 210 * pitch, 130 * pitch, .16, time + .36, .003, time + .45);
      }
    },
    /** Two dice hit the bottom of a tray, and then lie still. */
    dice(audio, out, start) {
      const hall = room(audio, out, .5, .18);
      [.3, .36, .47, .52, .62, .66, .72, .75, .78].forEach((at, i) => {
        const time = start + at * 1.7, loud = .5 * .82 ** i;
        rush(audio, hall, 1900 + i * 130, 2600 + i * 120, loud, time, .002, time + .035);
        tone(audio, hall, "triangle", 330 + i % 3 * 60, 210, loud * .5, time, .002, time + .06);
      });
    },
    /** A card turns over and over in the air. */
    flip(audio, out, start) {
      for (let i = 0; i < 9; i++) rush(audio, out, 500 + i * 40, 1300 + i * 70, .2 + .1 * Math.sin(i / 8 * Math.PI), start + i * .19, .05, start + i * .19 + .13);
    },
    /** It lands on what it was aimed at: a heavy blow. */
    orbHits(audio, out, start) {
      const hall = room(audio, out, 1.8, .4);
      tone(audio, hall, "sine", 150, 38, .9, start, .006, start + .9);
      rush(audio, hall, 260, 1500, .8, start, .01, start + .4);
      [1, 1.5, 2.1].forEach((part, i) => tone(audio, hall, "triangle", 220 * part, 215 * part, .12 / (i + 1), start + .02, .006, start + 1.3 - i * .25));
    },
    /** It lands on the bare table. */
    orbMisses(audio, out, start) {
      rush(audio, out, 900, 2200, .35, start, .004, start + .08);
      tone(audio, out, "triangle", 190, 120, .2, start, .004, start + .16);
    },
    /** Two soft wooden notes going up: it is your turn. */
    yourTurn(audio, out, start) {
      const hall = room(audio, out, .8, .2);
      [392, 523].forEach((pitch, i) => tone(audio, hall, "triangle", pitch, pitch * .995, .13, start + i * .12, .008, start + .38 + i * .16));
    },
    /** One lower note: it is the opponent's. */
    theirTurn(audio, out, start) { tone(audio, room(audio, out, .8, .2), "triangle", 262, 259, .11, start, .01, start + .42); },
    /** A breath of air and three clear bells going up. */
    spell(audio, out, start) {
      const hall = room(audio, out, 1.2, .35);
      rush(audio, hall, 350, 2600, .5, start, .28, start + .8);
      [587, 880, 1319].forEach((pitch, i) => {
        tone(audio, hall, "sine", pitch, pitch, .16, start + .12 + i * .07, .012, start + .95 + i * .1);
        tone(audio, hall, "triangle", pitch * 2.01, pitch * 2, .035, start + .12 + i * .07, .008, start + .5 + i * .1);
      });
    },
    /** What was on the stack happens: a small bell, one step higher for each one after the other. */
    resolve(audio, out, start, step = 0) {
      const hall = room(audio, out, 1, .3), pitch = 440 * 2 ** ([0, 2, 4, 7, 9, 12, 14, 16][Math.min(step, 7)] / 12);
      [1, 2.76, 5.4].forEach((part, i) => tone(audio, hall, "sine", pitch * part, pitch * part, .11 / (i * 1.8 + 1), start, .004, start + .75 - i * .22));
    },
    /** A creature tramples: its blocker is crushed, and what is left hits the player this many seconds later. */
    trample(audio, out, start, later = .4) {
      const hall = room(audio, out, 1.1, .25);
      tone(audio, hall, "sine", 120, 34, .9, start, .005, start + .5);
      for (let i = 0; i < 11; i++) { const time = start + i * .022 + Math.random() * .014; rush(audio, hall, 500 + Math.random() * 1500, 2600, .5 * .86 ** i, time, .002, time + .04); }
      rush(audio, hall, 180, 1100, .4, start + .06, later, start + later + .1);
      tone(audio, hall, "sine", 170, 42, .8, start + later, .005, start + later + .45);
      rush(audio, hall, 300, 1300, .5, start + later, .004, start + later + .16);
    },
    /** Somebody hums far inside a cave: five slow notes, and water that drips. */
    siren(audio, out, start) {
      const hall = room(audio, out, 3.4, .75);
      [[0, 440, 494, .9], [.8, 587, 580, 1.3], [2, 523, 494, .9], [2.8, 440, 392, 1], [3.7, 415, 440, 1.9]].forEach(([at, from, to, long]) => {
        for (const [part, loud] of [[1, .17], [1.006, .1], [2, .04], [3, .014]]) tone(audio, hall, "sine", from * part, to * part, loud, start + at, long * .35, start + at + long);
        rush(audio, hall, from * 2, from * 2.4, .02, start + at, long * .3, start + at + long);
      });
      for (const [at, pitch] of [[.4, 1500], [2.5, 1900], [4.9, 1350]]) tone(audio, hall, "sine", pitch, pitch * 1.5, .05, start + at, .004, start + at + .09);
    },
    /** A heavy blow, a growl under it and struck iron that rings for a long time. */
    legendary(audio, out, start) {
      const hall = room(audio, out, 3.2, .5), growl = audio.createWaveShaper(), dark = audio.createBiquadFilter();
      growl.curve = Float32Array.from({ length: 1025 }, (_, i) => Math.tanh((i / 512 - 1) * 5));
      dark.type = "lowpass";
      dark.Q.value = 4;
      dark.frequency.setValueAtTime(140, start);
      dark.frequency.exponentialRampToValueAtTime(1300, start + .38);
      dark.frequency.exponentialRampToValueAtTime(110, start + 1.9);
      growl.connect(dark).connect(fading(audio, .3, start, .3, start + 2)).connect(hall);
      for (const pitch of [55, 55.7, 82.4]) tone(audio, growl, "sawtooth", pitch, pitch * .97, .3, start, .1, start + 2);
      tone(audio, hall, "sine", 130, 36, .8, start + .3, .01, start + 1.7);
      rush(audio, hall, 110, 900, .8, start, .32, start + 1.1);
      [1, 1.48, 2.09, 2.56, 3.4].forEach((part, i) => tone(audio, hall, "sine", 196 * part, 195 * part, .13 / (i + 1), start + .3, .006, start + 2.6 - i * .3));
    }
  };

  /** Browsers only let a page make sounds after the player has clicked something. */
  function wake() {
    if (!volume) return;
    try {
      context ??= new AudioContext();
      if (context.state === "suspended") context.resume();
    } catch { /* A browser without sound can still be played on. */ }
  }
  addEventListener("pointerdown", wake, true);
  addEventListener("keydown", wake, true);

  function make(name, audio, level = volume, more = undefined, wait = 0) {
    const loudness = audio.createGain(), limit = audio.createDynamicsCompressor();
    loudness.gain.value = (level / 100) ** 2;
    limit.threshold.value = -14;
    limit.ratio.value = 12;
    limit.connect(loudness).connect(audio.destination);
    made[name](audio, limit, audio.currentTime + .01 + wait, more);
  }

  function play(name, more, wait) { if (volume && context?.state === "running") make(name, context, volume, more, wait); }

  const menu = document.createElement("details");
  menu.id = "sound-menu";
  menu.innerHTML = '<summary></summary><div><label for="sound-volume">Sounds</label><input id="sound-volume" type="range" min="0" max="100" step="5"><button type="button" class="decision-button"></button></div>';
  const [title, slider, button] = ["summary", "input", "button"].map(name => menu.querySelector(name));
  let before = volume || 60;
  function choose(next) {
    volume = next;
    if (volume) before = volume;
    title.textContent = volume ? "Sound" : "Sound off";
    slider.value = volume;
    button.textContent = volume ? "Turn off sound" : "Turn on sound";
  }
  function change(next) {
    choose(next);
    try { localStorage.setItem("sound", volume); } catch { }
    wake();
    play("spell");
    dispatchEvent(new Event("sound-changed"));
  }
  slider.addEventListener("change", () => change(Number(slider.value)));
  button.addEventListener("click", () => change(volume ? 0 : before));
  document.addEventListener("click", event => { if (!menu.contains(event.target)) menu.open = false; });
  choose(volume);
  document.querySelector(".top-actions").prepend(menu);

  /** How many have resolved since the stack was empty. */
  let resolved = 0;

  /** What the table heard: a legendary spell sounds heavier than the others. Only what the player may see counts. */
  function hear(events, view, previous) {
    if (view.phase === "PLAYING" && (previous.phase !== "PLAYING" || previous.activePlayer !== view.activePlayer)) play(view.activePlayer === view.you ? "yourTurn" : "theirTurn");
    if (previous.phase === "PLAYING" && events.some(event => ["LIBRARY_SHUFFLED", "HAND_AND_GRAVEYARD_SHUFFLED"].includes(event.type))) play("shuffle");
    if (events.some(event => ["SPELL_RESOLVED", "ABILITY_RESOLVED"].includes(event.type))) play("resolve", resolved++);
    if (!view.stack?.length) resolved = 0;
    const cast = events.filter(event => event.type === "SPELL_CAST");
    if (!cast.length) return;
    play(cast.some(event => isLegendary(cardOnStack(event.cardId, view))) ? "legendary" : "spell");
  }
  const cardOnStack = (id, view) => (view.stack || []).find(item => item.card?.id === id)?.card;
  const isLegendary = card => /\bLegendary\b/.test(card?.typeLine || "");

  /** Something else than a game needs the player. */
  const call = () => play("yourTurn");

  let voice = null;
  /** A voice says that somebody challenges the player. It follows the volume of the other sounds. */
  async function challenge() {
    if (!volume || context?.state !== "running") return;
    try {
      voice ??= fetch("/sound/challenge.mp3").then(async response => {
        if (!response.ok) throw new Error("No voice");
        return context.decodeAudioData(await response.arrayBuffer());
      });
      const source = context.createBufferSource(), loudness = context.createGain();
      source.buffer = await voice;
      loudness.gain.value = (volume / 100) ** 2;
      source.connect(loudness).connect(context.destination);
      source.start();
    } catch { voice = null; call(); }
  }

  return { hear, call, challenge, tale: name => play(name), trample: (wait, later) => play("trample", later, wait), swoosh: (cards, mine) => play("swoosh", { cards, mine }), dice: () => play("dice"), flip: () => play("flip"), lands: hit => play(hit ? "orbHits" : "orbMisses"), make, isLegendary, cardOnStack, on: () => volume > 0, turnOn: () => { if (!volume) change(before); } };
})();
