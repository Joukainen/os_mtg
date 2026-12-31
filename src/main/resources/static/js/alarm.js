// Rings for those who wait for a draft: a loud bell, and a message on the screen that is seen above other programs. It is off until the player
// turns it on, and the choice belongs to this browser. Uses $, state and shownName. The page must be open, since nothing is sent when it is closed.

window.alarm = (() => {
  /** How long it rings if nobody comes, in seconds. */
  const LONG = 24, STROKE = 1.6;
  /** The same player cannot make it ring again and again. In milliseconds. */
  const QUIET = { invited: 60_000, opened: 600_000 };
  let on = { invited: false, opened: false }, audio = null, ringing = null, message = null, title = "", known = null;
  const last = new Map();
  try { on = { ...on, ...JSON.parse(localStorage.getItem("draft-alarm") ?? "{}") }; } catch { }

  /** A browser only lets a page make sounds after somebody has clicked on it. */
  function wake() {
    if (!on.invited && !on.opened) return;
    try { audio ??= new AudioContext(); if (audio.state === "suspended") audio.resume().catch(() => { }); } catch { }
  }

  /** The whole alarm is planned at once, because a browser slows down the clocks of a page that nobody looks at. */
  function bell(seconds) {
    if (!audio) return;
    if (audio.state === "suspended") audio.resume().catch(() => { });
    const out = audio.createGain(), press = audio.createDynamicsCompressor(), start = audio.currentTime + .05;
    out.gain.value = .9;
    out.connect(press).connect(audio.destination);
    for (let at = 0; at < seconds; at += STROKE) for (const [later, loud] of [[0, 1], [.34, .8]]) {
      // The parts of a real bell, which are not whole steps apart.
      for (const [part, strength, long] of [[1, .5, 1.3], [2, .4, 1.1], [2.4, .32, .9], [3, .22, .7], [4.2, .16, .45], [5.4, .1, .3]]) {
        const source = audio.createOscillator(), gain = audio.createGain(), time = start + at + later;
        source.frequency.value = 560 * part;
        gain.gain.setValueAtTime(.0001, time);
        gain.gain.exponentialRampToValueAtTime(strength * loud, time + .004);
        gain.gain.exponentialRampToValueAtTime(.0001, time + long);
        source.connect(gain).connect(out);
        source.start(time);
        source.stop(time + long);
      }
    }
    return out;
  }

  function stop() {
    if (!ringing && !message && !title) return;
    ringing?.disconnect();
    ringing = null;
    message?.close();
    message = null;
    title = "";
    navigator.vibrate?.(0);
    window.draft?.showTitle();
  }

  function ring(words, about) {
    stop();
    ringing = bell(LONG);
    title = words;
    window.draft?.showTitle();
    try { navigator.vibrate?.(Array(12).fill([500, 300]).flat()); } catch { }
    try {
      if (window.Notification?.permission !== "granted") return;
      message = new Notification(words, { body: about, icon: "/img/os-badge.png", tag: "draft", requireInteraction: true });
      message.addEventListener("click", () => {
        window.focus();
        if ($("game").hidden) window.home.show("play");
        stop();
      });
    } catch { /* A phone does not allow it from a page. The bell still rings. */ }
  }

  function isQuiet(why, player) {
    const key = `${why} ${player}`, before = last.get(key) ?? -Infinity;
    if (performance.now() - before < QUIET[why]) return true;
    last.set(key, performance.now());
    return false;
  }

  function tableText(table) {
    const { kind, cards } = window.draft.nameOfTable(table);
    return `${kind}: ${cards}. ${table.players.length} of ${table.seats} players.`;
  }

  /** Called with everything the lobby says, before it is kept as the latest. What was there when the page was opened does not ring, except an invitation. */
  function lobby(news) {
    const before = known;
    known = { tables: new Set(news.drafts.map(table => table.id)), invitations: new Set(news.draftInvitations.map(({ draft }) => draft)) };
    // Somebody has sat down, so there is nothing left to answer.
    if (news.draft && !state.lobby?.draft) stop();
    if (news.draft) return;
    const invitation = news.draftInvitations.find(({ draft }) => !before?.invitations.has(draft));
    if (on.invited && invitation && !isQuiet("invited", invitation.from.name)) {
      const table = news.drafts.find(table => table.id === invitation.draft);
      ring(`${shownName(invitation.from)} invites you to a draft`, table ? tableText(table) : "");
      return;
    }
    if (!on.opened || !before || news.match || !$("game").hidden) return;
    const opened = news.drafts.find(table => !before.tables.has(table.id) && !known.invitations.has(table.id) && table.players.length < table.seats);
    if (opened && !isQuiet("opened", opened.players[0].name)) ring(`${shownName(opened.players[0])} has opened a draft table`, tableText(opened));
  }

  /** The draft where the player sits begins. Whoever looks at the page sees it. */
  function starts() { if (on.invited && (document.hidden || !document.hasFocus())) ring("Your draft starts now", "The first pack is on the table."); }

  function explain() {
    const said = $("alarm-note"), permission = window.Notification?.permission;
    said.textContent = !on.invited && !on.opened ? ""
      : `Keep this page open in a tab, and turn up the sound of the computer. After opening the page anew, click on it once, or the browser keeps it silent.${permission === "denied" ? " The browser does not allow messages from this page, so there is only the bell." : ""}`;
    $("alarm-try").hidden = !on.invited && !on.opened;
  }

  function initialize() {
    for (const why of ["invited", "opened"]) {
      const box = $(`alarm-${why}`);
      box.checked = Boolean(on[why]);
      box.addEventListener("change", async () => {
        on[why] = box.checked;
        try { localStorage.setItem("draft-alarm", JSON.stringify(on)); } catch { }
        if (!on.invited && !on.opened) stop();
        wake();
        explain();
        if (box.checked && window.Notification?.permission === "default") { await Notification.requestPermission().catch(() => { }); explain(); }
      });
    }
    $("alarm-try").addEventListener("click", event => { event.stopPropagation(); wake(); if (ringing) stop(); else ring("This is how it rings", "Move the mouse over the page, or press a key, and it stops."); });
    explain();
    addEventListener("pointerdown", wake, true);
    addEventListener("keydown", wake, true);
    // Whoever touches the page has come.
    let moved = 0;
    addEventListener("pointermove", event => { if (!title) { moved = 0; return; } moved += Math.abs(event.movementX) + Math.abs(event.movementY); if (moved > 60) { moved = 0; stop(); } });
    for (const type of ["pointerdown", "keydown"]) addEventListener(type, event => { if (event.target?.id !== "alarm-try") stop(); });
  }

  return { lobby, starts, initialize, title: () => title };
})();
