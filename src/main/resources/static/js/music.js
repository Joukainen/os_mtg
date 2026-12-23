/*
 * Quiet music on the start page: a lute, sometimes with a flute. The tune is written for this game and played here from tones, so there is no
 * recording and nobody else's rights. It is silent in games and drafts, and while the player looks at another page. Uses $ and window.sounds.
 */
window.music = (() => {
  const EIGHTH = .4, REST = 14, KEY = "music";
  // A part is eight bars of six eighths: the chord of each bar, and the tune as pitch:eighths.
  const parts = {
    first: { chords: "Dm C Dm Am F G Am Dm", tune: "A4:3 G4:1 F4:2 E4:3 F4:1 G4:2 F4:2 E4:2 D4:2 E4:4 A3:2 A4:3 B4:1 C5:2 B4:2 A4:2 G4:2 E4:2 F4:1 E4:1 C4:2 D4:6" },
    second: { chords: "Dm G F C Dm C Am Dm", tune: "D5:3 C5:1 A4:2 B4:3 A4:1 G4:2 A4:2 C5:2 A4:2 G4:4 E4:2 F4:3 G4:1 A4:2 G4:2 E4:2 C4:2 E4:3 D4:1 C4:2 D4:6" },
    third: { chords: "G G Dm Dm C F Am Dm", tune: "G4:4 B4:2 D5:4 B4:2 A4:6 F4:2 G4:2 A4:2 G4:4 E4:2 A4:4 F4:2 E4:2 C4:2 E4:2 D4:6" }
  };
  /** The strings that are plucked under the tune: the lowest on the first beat, the others after it. */
  const chords = { Dm: "D2 A3 D3 F3", C: "C3 G3 E3 G3", Am: "A2 E3 C3 E3", F: "F2 C3 A3 C3", G: "G2 D3 B3 D3" };

  let context = null, out = null, volume = 50, playing = false, waiting = 0, timer = 0, notes = [], from = 0;
  try { volume = Math.min(100, Math.max(0, Number(localStorage.getItem(KEY) ?? 50))) || 0; } catch { }
  let before = volume || 50;

  const pitch = name => 440 * 2 ** (("C D EF G A B".indexOf(name[0]) - 9) / 12 + Number(name[1]) - 4);

  /** Everything that is played in one round, with the time from its start. The parts between the first and the last change places. */
  function round() {
    const [one, other] = Math.random() < .5 ? ["second", "third"] : ["third", "second"], all = [];
    const order = [["first"], ["first", true], [one], ["first"], [other, true], ["second", true], ["first"]];
    order.forEach(([name, flute], part) => {
      const start = part * 48, tune = parts[name].tune.split(" ").map(note => note.split(":"));
      let at = start;
      for (const [note, length] of tune) {
        all.push({ at, pitch: pitch(note), level: at % 6 ? .5 : .62, sound: "lute" });
        if (flute) all.push({ at, pitch: pitch(note) * 2, level: .055, sound: "flute", length: Number(length) });
        at += Number(length);
      }
      parts[name].chords.split(" ").forEach((chord, bar) => {
        const [low, ...rest] = chords[chord].split(" "), first = start + bar * 6;
        all.push({ at: first, pitch: pitch(low), level: .5, sound: "lute" });
        // The last bar of a part only lets the low string ring.
        if (bar < 7) rest.forEach((note, i) => all.push({ at: first + 2 + i, pitch: pitch(note), level: .26, sound: "lute" }));
      });
    });
    return { notes: all.sort((a, b) => a.at - b.at), length: order.length * 48 * EIGHTH + REST };
  }

  /** A plucked string: a short noise that goes round and loses its sharp edges, as in the method of Karplus and Strong. */
  const strings = new Map();
  function string(audio, frequency) {
    const key = Math.round(frequency * 100);
    if (strings.has(key)) return strings.get(key);
    const rate = audio.sampleRate, period = rate / frequency - .5, size = Math.floor(period), part = period - size;
    const buffer = audio.createBuffer(1, Math.floor(rate * 3), rate), data = buffer.getChannelData(0);
    let last = 0, sum = 0;
    for (let i = 0; i < size; i++) sum += data[i] = last = last * .55 + (Math.random() * 2 - 1) * .45;
    for (let i = 0; i < size; i++) data[i] -= sum / size;
    const kept = .5 * Math.min(.9992, .001 ** (1 / (frequency * 4.5)));
    for (let i = size + 1; i < data.length; i++) {
      const back = i - size, now = data[back] * (1 - part) + data[back - 1] * part, older = back > 1 ? data[back - 1] * (1 - part) + data[back - 2] * part : now;
      data[i] = (now + older) * kept;
    }
    let most = 0;
    for (const value of data) most = Math.max(most, Math.abs(value));
    for (let i = 0; i < data.length; i++) data[i] *= Math.min(1, (data.length - i) / (rate * .3)) / most;
    strings.set(key, buffer);
    return buffer;
  }

  function play(audio, to, note, start) {
    const gain = audio.createGain();
    gain.connect(to);
    if (note.sound === "lute") {
      const source = audio.createBufferSource();
      source.buffer = string(audio, note.pitch);
      gain.gain.value = note.level * (.9 + Math.random() * .2);
      source.connect(gain);
      source.start(start);
      return;
    }
    const end = start + note.length * EIGHTH, tone = audio.createOscillator(), sway = audio.createOscillator(), depth = audio.createGain();
    tone.type = "triangle";
    tone.frequency.value = note.pitch;
    sway.frequency.value = 4.6;
    depth.gain.setValueAtTime(0, start);
    depth.gain.linearRampToValueAtTime(note.pitch * .004, start + .7);
    sway.connect(depth).connect(tone.frequency);
    gain.gain.setValueAtTime(0, start);
    gain.gain.linearRampToValueAtTime(note.level, start + .09);
    gain.gain.setValueAtTime(note.level, Math.max(start + .09, end - .1));
    gain.gain.linearRampToValueAtTime(0, end + .06);
    tone.connect(gain);
    for (const each of [tone, sway]) { each.start(start); each.stop(end + .1); }
  }

  /** The way from the notes to the loudspeakers, through a small hall. */
  function hall(audio, to) {
    const input = audio.createGain(), warm = audio.createBiquadFilter(), echo = audio.createConvolver(), wet = audio.createGain();
    const buffer = audio.createBuffer(2, audio.sampleRate * 2.4, audio.sampleRate);
    for (let channel = 0; channel < 2; channel++) {
      const data = buffer.getChannelData(channel);
      for (let i = 0; i < data.length; i++) data[i] = (Math.random() * 2 - 1) * (1 - i / data.length) ** 3.5;
    }
    echo.buffer = buffer;
    wet.gain.value = .3;
    warm.type = "lowpass";
    warm.frequency.value = 3200;
    input.gain.value = .95;
    input.connect(warm).connect(to);
    warm.connect(echo).connect(wet).connect(to);
    return input;
  }

  /** Lays out the notes of the next seconds. The clock of the context stands still while the music is off, so that it goes on where it was. */
  function lay() {
    const until = context.currentTime + 2.5;
    for (;;) {
      if (!notes.length) {
        const next = round();
        from = Math.max(from, context.currentTime + .1);
        notes = next.notes.map(note => ({ ...note, start: from + note.at * EIGHTH + Math.random() * .012 }));
        from += next.length;
      }
      if (notes[0].start > until) return;
      const note = notes.shift();
      play(context, out.input, note, Math.max(note.start, context.currentTime));
    }
  }

  const wanted = () => volume > 0 && window.sounds.on() && !$("lobby").hidden && $("draft").hidden && !window.draft.isActive() && !document.hidden;

  function fade(to, seconds) {
    const gain = out.loudness.gain, now = context.currentTime;
    gain.cancelScheduledValues(now);
    gain.setValueAtTime(gain.value, now);
    gain.linearRampToValueAtTime(to, now + seconds);
  }

  function begin() {
    if (!wanted()) return;
    try {
      if (!context) {
        context = new AudioContext();
        const loudness = context.createGain();
        loudness.gain.value = 0;
        loudness.connect(context.destination);
        out = { loudness, input: hall(context, loudness) };
      }
      // Until the player has clicked something, the browser may keep it silent. The next click then comes here again.
      if (context.state !== "running") { context.resume().then(() => { if (!playing) begin(); }, () => {}); return; }
    } catch { return; /* A browser without sound can still be played on. */ }
    playing = true;
    fade((volume / 100) ** 2, 2.5);
    lay();
    clearInterval(timer);
    timer = setInterval(lay, 700);
  }

  function end() {
    if (!playing) return;
    playing = false;
    clearInterval(timer);
    fade(0, .8);
    setTimeout(() => { if (!playing) context.suspend(); }, 900);
  }

  /** Waits a moment before it begins, so that nothing is heard when the start page is only shown in passing. */
  function check(delay = 1200) {
    clearTimeout(waiting);
    if (!wanted()) end();
    else if (!playing) waiting = setTimeout(begin, delay);
  }

  const button = document.createElement("button"), row = document.createElement("label"), slider = document.createElement("input");
  button.type = "button";
  button.id = "music-button";
  button.title = "Music on the start page";
  slider.type = "range";
  slider.min = 0;
  slider.max = 100;
  slider.step = 5;
  slider.id = "music-volume";
  row.append("Music on the start page", slider);
  function show() {
    const on = volume > 0 && window.sounds.on();
    button.textContent = on ? "♪ Music" : "♪ Music off";
    button.setAttribute("aria-pressed", on);
    slider.value = volume;
  }
  function change(next) {
    volume = next;
    if (volume) before = volume;
    try { localStorage.setItem(KEY, volume); } catch { }
    show();
    if (playing && volume) fade((volume / 100) ** 2, .2);
    check(0);
  }
  button.addEventListener("click", () => {
    const on = volume > 0 && window.sounds.on();
    if (!on) window.sounds.turnOn();
    change(on ? 0 : before);
  });
  slider.addEventListener("input", () => change(Number(slider.value)));
  $("sound-menu").before(button);
  $("sound-menu").querySelector("button").before(row);
  show();

  addEventListener("pointerup", () => { if (!playing) check(300); });
  addEventListener("keyup", () => { if (!playing) check(300); });
  addEventListener("sound-changed", () => { show(); check(0); });
  document.addEventListener("visibilitychange", () => check());
  const changes = new MutationObserver(() => check());
  for (const id of ["lobby", "draft"]) changes.observe($(id), { attributes: true, attributeFilter: ["hidden"] });
  check();

  return { round, play, hall, isPlaying: () => playing };
})();
