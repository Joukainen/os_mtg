/*
 * The quiet background of a painted table: warm springs, wind, fire, birds. It is only heard in a game, and it has a volume of its own beside the
 * other sounds. The files are made for this game. Each one goes round for two minutes and a half, and only the table that is used is fetched. Uses $ and window.sounds.
 */
window.tableSounds = (() => {
  const KEY = "table-sounds", FROM = .5, ROUND = 144;
  const known = ["badlands", "bayou", "plateau", "savannah", "scrubland", "taiga", "tropical-island", "tundra", "underground-sea", "volcanic-island", "grid-hall", "factory-forest"];
  /** Fire and wind fit in the hall of the robot, and in the street of the factory too. */
  const files = { "grid-hall": "badlands", "factory-forest": "badlands" };
  /** Somebody asks for Joukainen, softly, where nobody sings: this many seconds into a round, but not in every round. */
  const CALL = { table: "underground-sea", file: "joukainen", at: 41, loud: 1.3, sea: .6 };
  let context = null, volume = 60, asked = "", playing = null;
  try { volume = Math.min(100, Math.max(0, Number(localStorage.getItem(KEY) ?? 60))) || 0; } catch { }
  let before = volume || 60;

  function wanted() {
    const table = document.documentElement.dataset.table || "";
    return volume > 0 && window.sounds.on() && !$("game").hidden && !document.hidden && known.includes(table) ? table : "";
  }

  async function load(name) {
    const response = await fetch(`/sound/tables/${files[name] || name}.mp3`);
    if (!response.ok) throw new Error(`No sound for ${name}`);
    return context.decodeAudioData(await response.arrayBuffer());
  }

  function fade(gain, to, seconds) {
    const now = context.currentTime;
    gain.cancelScheduledValues(now);
    gain.setValueAtTime(gain.value, now);
    gain.linearRampToValueAtTime(to, now + seconds);
  }

  function source(buffer, to) {
    const made = context.createBufferSource();
    made.buffer = buffer;
    made.connect(to);
    return made;
  }

  /** Lays the call on one of the next rounds. It goes on for as long as the table is heard. */
  function callLater(table, buffer, rounds = 0) {
    if (playing !== table) return;
    const at = CALL.at - FROM + Math.random() * 5, round = Math.ceil((context.currentTime - table.began - at) / ROUND) + rounds;
    const quiet = context.createGain(), call = source(buffer, quiet);
    quiet.gain.value = CALL.loud;
    quiet.connect(table.loudness);
    const start = table.began + round * ROUND + at;
    call.start(start);
    // The sea lies down a little while she sings.
    table.bed.gain.setTargetAtTime(CALL.sea, start, .8);
    table.bed.gain.setTargetAtTime(1, start + buffer.duration - 1.5, 1.2);
    call.addEventListener("ended", () => callLater(table, buffer, Math.floor(Math.random() * 2)));
    table.calls = [call];
  }

  async function begin(table) {
    try {
      // The files hold no more than this, and it takes half the memory.
      context ??= new AudioContext({ sampleRate: 24000 });
      // Until the player has clicked something, the browser may keep it waiting here.
      if (context.state !== "running") await context.resume();
      const [buffer, call] = await Promise.all([load(table), table === CALL.table ? load(CALL.file) : null]);
      if (asked !== table) return;
      const loudness = context.createGain(), bed = context.createGain(), round = source(buffer, bed);
      loudness.gain.value = 0;
      bed.connect(loudness);
      loudness.connect(context.destination);
      round.loop = true;
      round.loopStart = FROM;
      round.loopEnd = FROM + ROUND;
      round.start(context.currentTime, FROM);
      playing = { table, round, bed, loudness, began: context.currentTime, calls: [] };
      fade(loudness.gain, (volume / 100) ** 2, 3);
      if (call) callLater(playing, call);
    } catch { if (asked === table) asked = ""; /* A table without sound can still be played on. */ }
  }

  function end() {
    if (!playing) return;
    const { round, loudness, calls } = playing;
    playing = null;
    fade(loudness.gain, 0, 1);
    for (const sound of [round, ...calls]) sound.stop(context.currentTime + 1.1);
    setTimeout(() => { loudness.disconnect(); if (!asked) context.suspend(); }, 1300);
  }

  function check() {
    const table = wanted();
    if (table === asked) return;
    asked = table;
    end();
    if (table) begin(table);
  }

  const row = document.createElement("label"), slider = document.createElement("input"), button = document.createElement("button");
  slider.type = "range";
  slider.min = 0;
  slider.max = 100;
  slider.step = 5;
  slider.id = "table-volume";
  row.append("Background in a game", slider);
  button.type = "button";
  button.id = "table-sound-button";
  button.className = "decision-button secondary";
  function change(next) {
    volume = next;
    if (volume) before = volume;
    try { localStorage.setItem(KEY, volume); } catch { }
    show();
    if (playing && volume) fade(playing.loudness.gain, (volume / 100) ** 2, .2);
    check();
  }
  function show() {
    slider.value = volume;
    button.textContent = volume ? "Turn off background" : "Turn on background";
  }
  slider.addEventListener("input", () => change(Number(slider.value)));
  button.addEventListener("click", () => {
    if (!volume && !window.sounds.on()) window.sounds.turnOn();
    change(volume ? 0 : before);
  });
  $("sound-menu").querySelector("div").append(row, button);
  show();

  for (const happened of ["pointerup", "keyup"]) addEventListener(happened, () => {
    if (asked && context?.state === "suspended") context.resume().catch(() => {});
    check();
  });
  addEventListener("sound-changed", check);
  document.addEventListener("visibilitychange", check);
  new MutationObserver(check).observe($("game"), { attributes: true, attributeFilter: ["hidden"] });
  new MutationObserver(check).observe(document.documentElement, { attributes: true, attributeFilter: ["data-table"] });
  check();

  return { now: () => playing && { table: playing.table, calls: playing.calls.length, seconds: context.currentTime - playing.began } };
})();
