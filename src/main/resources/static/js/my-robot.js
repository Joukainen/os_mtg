// For the owner of a robot: what it has learned, and, during a game against it, what it decided and what else it could have done, with lessons from that.
// Nobody else gets this from the server. The robot waits while its owner looks.
// Uses $, state, send and addActionButton from app.js. docs/PROTOCOL.md says what a lesson is.

window.myRobot = (() => {
  const REFRESH = 2 * 60_000, SHOWN_AT_FIRST = 12;
  let school = null, chosen = null, lesson = null, dialog = null, timer = null, quiet = false, all = false, advising = false, editing = null;
  /** Which parts of the page are open. */
  const unfolded = new Set(), WRITING = "robot-writing";

  /** What is being written is kept in this browser until it is sent, so that it is there after a new login. */
  const writing = text => {
    try {
      if (text === undefined) return localStorage.getItem(WRITING) || "";
      if (text) localStorage.setItem(WRITING, text); else localStorage.removeItem(WRITING);
    } catch { /* The browser does not keep anything. */ }
    return "";
  };

  const make = (name, className = "", text = "") => Object.assign(document.createElement(name), { className, textContent: text });
  const named = kind => kind.toLowerCase().replaceAll("_", " ");
  const stepText = step => ({ PRECOMBAT_MAIN: "first main phase", POSTCOMBAT_MAIN: "second main phase", MULLIGANS: "first hand" })[step] || named(step);
  const robot = () => state.lobby?.ownRobot;

  // Words

  function deedText({ act, card, target, theirs, asked }, withTarget = true) {
    const aim = !target || !withTarget ? "" : target === "PLAYER" ? theirs ? " on the opponent" : " on itself" : ` on ${target} (${theirs ? "the opponent's" : "its own"})`;
    return ({ PLAY_LAND: `play ${card}`, CAST: `cast ${card}`, USE: `use ${card}`, ATTACK: `attack with ${card}`, BLOCK: `block with ${card}`, TAKE: `choose ${card} (${named(asked || "")})`,
      KEEP: "keep the hand", MULLIGAN: "take a mulligan" })[act] + aim;
  }

  /** The name of a number, and how it is told in a sentence, with # for the number. */
  const numbers = { LANDS: ["Its lands", "it has # lands"], THEIR_LANDS: ["The opponent's lands", "the opponent has # lands"], HAND: ["Its hand", "it holds # cards"],
    THEIR_HAND: ["The opponent's hand", "the opponent holds # cards"], LIFE: ["Its life", "it has # life"], THEIR_LIFE: ["The opponent's life", "the opponent has # life"],
    LANDS_IN_HAND: ["Lands in its hand", "it holds # lands"], TURN: ["Turn", "the turn is # "] };

  const conditionText = ({ what, text, compare, number }) => numbers[what] ? numbers[what][1].replace("#", `${compare === "AT_MOST" ? "at most" : "at least"} ${number}`).trim() : ({
    OWN_TURN: "it is its own turn", THEIR_TURN: "it is the opponent's turn", STEP: `it is the ${stepText(text || "")}`, OUT: `it has ${text} in play`, NOT_OUT: `it does not have ${text} in play`,
    THEY_HAVE: `the opponent has ${text} in play`, THEY_LACK: `the opponent does not have ${text} in play`, IN_HAND: `it holds ${text}`, NOT_IN_HAND: `it does not hold ${text}` })[what];

  const capital = text => text[0].toUpperCase() + text.slice(1);
  const lessonText = ({ verdict, deed, when }) => `${verdict === "DO" ? capital(deedText(deed)) : `Do not ${deedText(deed)}`}${when.length ? ` when ${when.map(conditionText).join(", and ")}` : ", always"}.`;

  // The page

  function lessonList() {
    const list = make("ul", "robot-lessons");
    for (const one of school.lessons) {
      const row = make("li"), label = make("label"), box = Object.assign(make("input"), { type: "checkbox", checked: one.on });
      box.addEventListener("change", () => send("CHANGE_LESSON", { payload: { lesson: one.id, on: box.checked } }));
      label.append(box, make("span", "", lessonText(one)));
      row.append(label);
      addActionButton(row, "Take away", () => send("CHANGE_LESSON", { payload: { lesson: one.id } }), "secondary");
      list.append(row);
    }
    return list;
  }

  /** Where the owner writes advice at any time. What is being written stays when the page is drawn again. */
  function adviceField(kept) {
    const before = $("robot-advice"), field = make("textarea"), box = make("div", "robot-advice"), told = make("p", "teach-told", kept ? "Kept. You can write the next one." : "");
    Object.assign(field, { id: "robot-advice", maxLength: 3000, rows: 9, value: kept ? writing("") : before?.value || writing(), placeholder: "For example: hold Boomerang until the opponent has only one land under Winter Orb." });
    field.setAttribute("aria-label", "Advice for your robot, in your own words");
    told.setAttribute("role", "status");
    field.addEventListener("input", () => writing(field.value));
    box.append(field);
    addActionButton(box, "Keep it", () => { if (field.value.trim()) { advising = true; send("NOTE_ROBOT", { payload: { text: field.value } }); } });
    box.append(told);
    return box;
  }

  /** How it plays one deck. Every deck has its own. */
  function habitList(deck) {
    const list = make("div", "robot-habits");
    for (const { id, title, choices } of school.habits) {
      const row = make("div"), all = make("div", "robot-ways"), now = school.ways[deck]?.[id] || "USUAL";
      all.setAttribute("role", "group");
      all.setAttribute("aria-label", `${title}, ${deck}`);
      for (const { way, text } of choices) {
        const button = Object.assign(make("button", "", text), { type: "button", id: `habit ${id} ${way} ${deck}` });
        button.setAttribute("aria-pressed", String(way === now));
        button.addEventListener("click", () => { if (way !== now) send("SET_HABIT", { payload: { deck, habit: id, way } }); });
        all.append(button);
      }
      row.append(make("span", "", title), all);
      list.append(row);
    }
    return list;
  }

  /** What it plays by from the beginning. Each part can be turned off, or answered in the owner's own words. */
  function conceptList() {
    const all = make("div", "robot-concepts");
    for (const name of [...new Set(school.concepts.map(({ deck }) => deck))]) {
      const list = make("ul", "robot-lessons");
      for (const one of school.concepts.filter(({ deck }) => deck === name)) {
        const row = make("li"), label = make("label"), box = Object.assign(make("input"), { type: "checkbox", checked: one.on }), told = make("ul");
        box.addEventListener("change", () => send("TURN_CONCEPT", { payload: { concept: one.id, on: box.checked } }));
        label.append(box, make("b", "", one.title));
        told.append(...one.text.map(text => make("li", "", text)));
        row.append(label);
        addActionButton(row, "Say it better", () => {
          const field = $("robot-advice");
          field.value = `${name}, about "${one.title}": `;
          writing(field.value);
          field.focus();
          field.scrollIntoView({ block: "center" });
        }, "secondary");
        row.append(told);
        list.append(row);
      }
      all.append(make("h3", "", name), list);
    }
    return all;
  }

  /** Everything the owner has written. It can be changed or taken away at any time. */
  function noteList() {
    const list = make("ul", "robot-notes"), day = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "long", hour: "2-digit", minute: "2-digit" });
    for (const note of school.notes) {
      const row = make("li"), buttons = make("div", "robot-note-buttons");
      if (editing === note.id) {
        const field = Object.assign(make("textarea"), { id: "robot-note-text", maxLength: 3000, rows: 6, value: $("robot-note-text")?.value ?? note.text });
        field.setAttribute("aria-label", "Your advice");
        addActionButton(buttons, "Save", () => { if (field.value.trim()) { editing = null; send("CHANGE_NOTE", { payload: { note: note.id, text: field.value } }); } });
        addActionButton(buttons, "Cancel", () => { editing = null; drawPage(); }, "secondary");
        row.append(field, buttons);
      } else {
        addActionButton(buttons, "Change", () => { editing = note.id; $("robot-note-text")?.remove(); drawPage(); $("robot-note-text").focus(); }, "secondary");
        addActionButton(buttons, "Take away", () => send("CHANGE_NOTE", { payload: { note: note.id } }), "secondary");
        row.append(make("p", "", note.text), make("small", "", `${note.changed ? `Changed ${day.format(new Date(note.changed))}` : day.format(new Date(note.at))}${note.deck ? `, about ${note.deck} in turn ${note.turn}` : note.turn ? `, in turn ${note.turn} of a game` : ""}`),
          make("p", "robot-built", note.built ? `Built in: ${note.built}` : "Not built in yet."), buttons);
      }
      list.append(row);
    }
    return list;
  }

  function drawPage(kept = false) {
    const root = $("robot-page");
    if (!school) return;
    const focused = document.activeElement?.id?.startsWith("habit ") ? document.activeElement.id : null;
    const column = make("div", "home-column"), deck = make("label", "say robot-deck", "It plays "), choice = make("select");
    const group = (label, names) => { const all = Object.assign(document.createElement("optgroup"), { label }); all.append(...names.map(name => new Option(name, name))); return all; };
    choice.append(new Option(`${school.decks.join(" and ")} in turn`, ""), group("It has concepts for", school.decks));
    if (school.savedDecks.length) choice.append(group("Your decks", school.savedDecks));
    choice.value = school.deck || "";
    choice.addEventListener("change", () => send("ROBOT_DECK", { payload: { deck: choice.value || null } }));
    deck.append(choice, ".");
    const about = make("p", "", school.savedDecks.includes(school.deck) ? "It plays this deck by simple rules until you have written concepts for it."
      : school.savedDecks.length ? "All the decks you have saved under Decks are in the list." : "Save a deck under Decks, and it can play that one too.");
    // The owner's own words come first, and everything else is out of the way until it is wanted.
    column.append(make("h1", "", school.robot), deck, adviceField(kept));
    if (school.notes.length) column.append(noteList());

    const fold = (title, ...content) => {
      const box = make("details", "robot-fold");
      box.open = unfolded.has(title);
      box.addEventListener("toggle", () => box.open ? unfolded.add(title) : unfolded.delete(title));
      box.append(make("summary", "", title), ...content);
      column.append(box);
    };
    const results = make("ul", "robot-results");
    for (const name of [...new Set(school.results.map(result => result.deck))]) {
      const games = school.results.filter(result => result.deck === name), won = games.filter(result => result.won).length;
      results.append(make("li", "", `${name}: ${won} won and ${games.length - won} lost against you`));
    }
    if (results.children.length) fold("Results", results);
    fold("What it knows already", make("p", "", "This is everything that is built in. Claudia builds what you write into it, and it does not change by itself. Without a concept, it plays by simple rules, like the other robots."), about, conceptList());
    fold("What you have taught it in games", make("p", "", "Press \"Teach your robot\" beside the other buttons during a game. It waits while you look, and does what you say from its next choice."), school.lessons.length ? lessonList() : make("p", "", "Nothing yet."));
    fold("Settings", make("p", "", "Each deck has its own. They hold from its next choice and go before the concepts."), ...(school.deck ? [school.deck] : school.decks).flatMap(name => [make("h3", "", name), habitList(name)]));
    fold("Your drafts", make("p", "", `${school.drafts ? `It has all your picks, the deck and the result from ${school.drafts} ${school.drafts === 1 ? "draft" : "drafts"}.` : "It has none of your drafts yet."} It gets them when a draft is over, never before. It does not copy you: they show what wins.`));
    root.replaceChildren(column);
    if (kept) $("robot-advice").focus();
    else if (focused) $(focused)?.focus();
  }

  // The window during a game

  function open() {
    if (dialog) return;
    all = false;
    dialog = make("dialog", "question teach");
    dialog.addEventListener("close", closed);
    document.body.append(dialog);
    dialog.append(make("p", "", "Asking the robot…"));
    dialog.showModal();
    send("MY_ROBOT", { payload: { looking: true } });
    // The server lets it go on after a while, in case the window is gone.
    timer = setInterval(() => { quiet = true; send("MY_ROBOT", { payload: { looking: true } }); }, REFRESH);
  }

  function closed() {
    clearInterval(timer);
    dialog.remove();
    dialog = chosen = lesson = null;
    send("MY_ROBOT", { payload: { looking: false } });
  }

  function draw(told = "") {
    if (!dialog) return;
    const top = make("div", "teach-top"), columns = make("div", "teach-columns"), moments = make("div", "teach-moments"), detail = make("div", "teach-detail"), line = make("p", "teach-told", told);
    line.setAttribute("role", "status");
    top.append(make("h2", "", `Teach ${school.robot}`));
    addActionButton(top, "Back to the game", () => dialog.close());
    if (!school.moments.length) detail.append(make("p", "", "It has not decided anything in this game yet."));
    if (!school.moments.some(({ id }) => id === chosen)) chosen = (school.moments.find(({ did }) => did.length) || school.moments[0])?.id;
    for (const moment of school.moments) {
      const button = make("button", "teach-moment"), what = moment.did.map(deed => capital(deedText(deed))).join(". ") || "Did nothing";
      button.type = "button";
      button.setAttribute("aria-pressed", String(moment.id === chosen));
      button.append(make("small", "", `Turn ${moment.turn}, ${moment.ownTurn ? "its" : "your"} ${stepText(moment.step)}`), make("span", "", what));
      button.addEventListener("click", () => { chosen = moment.id; lesson = null; all = false; draw(); });
      moments.append(button);
    }
    const moment = school.moments.find(({ id }) => id === chosen);
    if (moment) { if (lesson) drawLesson(detail, moment); else drawMoment(detail, moment); }
    columns.append(moments, detail);
    const at = dialog.querySelector(".teach-moments")?.scrollTop || 0;
    dialog.replaceChildren(top, line, columns);
    dialog.querySelector(".teach-moments").scrollTop = at;
  }

  function deedRow(moment, deeds) {
    const row = make("li"), [first] = deeds, aims = deeds.length > 1 && make("select");
    row.append(make("span", "teach-deed", capital(deedText(first, !aims))));
    if (first.text) row.append(make("small", "", first.text));
    if (aims) {
      aims.setAttribute("aria-label", "What it is aimed at");
      aims.append(...deeds.map((deed, index) => new Option(deedText(deed).slice(deedText(deed, false).length + 1), index)));
      row.append(aims);
    }
    const buttons = make("div"), begin = verdict => () => {
      const deed = deeds[aims ? aims.value : 0], one = moment.conditions.find(({ what }) => what.endsWith("_TURN")), step = moment.conditions.find(({ what }) => what === "STEP");
      // Something to do is nearly always about when to do it.
      const when = verdict === "DO" ? [["CAST", "USE"].includes(deed.act) && one, deed.act === "USE" && step].filter(Boolean) : [];
      lesson = { verdict, deed, when: new Set(when), numbers: new Map(), added: [] };
      draw();
    };
    addActionButton(buttons, "Do this", begin("DO"));
    addActionButton(buttons, "Don't do this", begin("DONT"), "secondary");
    row.append(buttons);
    return row;
  }

  function deedList(moment, deeds) {
    const list = make("ul", "teach-deeds");
    const groups = [...Map.groupBy(deeds, ({ act, card, ability }) => `${act} ${card} ${ability}`).values()];
    list.append(...groups.slice(0, all ? undefined : SHOWN_AT_FIRST).map(group => deedRow(moment, group)));
    if (groups.length > SHOWN_AT_FIRST && !all) { const row = make("li"); addActionButton(row, `Show ${groups.length - SHOWN_AT_FIRST} more`, () => { all = true; draw(); }, "secondary"); list.append(row); }
    return list;
  }

  function drawMoment(root, moment) {
    root.append(make("p", "teach-hand", moment.hand.length ? `It held: ${moment.hand.join(", ")}` : "It held no cards."));
    root.append(make("h3", "", moment.did.length ? "It did this" : "It did nothing"));
    if (moment.did.length) root.append(deedList(moment, moment.did));
    if (moment.could.length) root.append(make("h3", "", "It could also have done this"), deedList(moment, moment.could));
    const note = make("textarea");
    Object.assign(note, { maxLength: 3000, rows: 3, placeholder: "Something it cannot be told above? Write it in your own words. Claudia reads it together with what the robot saw, and builds it in." });
    note.setAttribute("aria-label", "A note to Claudia");
    root.append(make("h3", "", "In your own words"), note);
    addActionButton(root, "Keep the note", () => { if (note.value.trim()) send("NOTE_ROBOT", { payload: { moment: moment.id, text: note.value } }); }, "secondary");
  }

  function drawLesson(root, moment) {
    const { verdict, deed } = lesson, sentence = make("p", "teach-sentence");
    const conditions = () => [...lesson.when, ...lesson.numbers.values(), ...lesson.added];
    const retell = () => { sentence.textContent = lessonText({ verdict, deed, when: conditions() }); };
    const tick = (list, text, on, change) => {
      const label = make("label", "teach-tick"), box = Object.assign(make("input"), { type: "checkbox", checked: on });
      box.addEventListener("change", () => { change(box.checked); retell(); });
      label.append(box, make("span", "", text));
      list.append(label);
      return label;
    };
    root.append(sentence);
    if (verdict === "DONT" && deed.target) {
      tick(root, "Not whatever it is aimed at", false, on => { lesson.deed = on ? { ...deed, target: null, theirs: null } : deed; draw(); });
    } else if (verdict === "DONT" && lesson.deed.target === null && moment.did.concat(moment.could).some(one => one.card === deed.card && one.ability === deed.ability && one.target)) {
      root.append(make("p", "teach-hand", "This is about every target."));
    }
    root.append(make("h3", "", "Only when all of this is so. Tick nothing for always."));
    const list = make("div", "teach-ticks");
    for (const condition of moment.conditions) {
      if (["NOT_OUT", "NOT_IN_HAND"].includes(condition.what)) continue;
      if (!numbers[condition.what]) {
        tick(list, capital(conditionText(condition)), lesson.when.has(condition), on => { if (on) lesson.when.add(condition); else lesson.when.delete(condition); });
        continue;
      }
      const kept = lesson.numbers.get(condition.what), compare = make("select"), number = Object.assign(make("input"), { type: "number", min: -99, max: 999, value: kept?.number ?? condition.number });
      compare.append(new Option("at least", "AT_LEAST"), new Option("at most", "AT_MOST"));
      compare.value = kept?.compare || "AT_LEAST";
      const change = on => { if (on) lesson.numbers.set(condition.what, { what: condition.what, compare: compare.value, number: Number(number.value) || 0 }); else lesson.numbers.delete(condition.what); };
      const row = tick(list, `${numbers[condition.what][0]}:`, Boolean(kept), change), box = row.querySelector("input");
      for (const field of [compare, number]) field.addEventListener("input", () => { box.checked = true; change(true); retell(); });
      row.append(compare, number);
    }
    for (const [what, title] of [["NOT_OUT", "It does not have this in play…"], ["NOT_IN_HAND", "It does not hold this…"]]) {
      const missing = make("select");
      missing.setAttribute("aria-label", title);
      const left = moment.conditions.filter(condition => condition.what === what && !lesson.added.includes(condition));
      missing.append(new Option(title, ""), ...left.map((condition, index) => new Option(condition.text, index)));
      missing.addEventListener("change", () => { if (missing.value !== "") { lesson.added.push(left[missing.value]); draw(); } });
      list.append(missing);
    }
    for (const condition of lesson.added) tick(list, capital(conditionText(condition)), true, () => { lesson.added = lesson.added.filter(one => one !== condition); draw(); });
    const buttons = make("div", "teach-buttons");
    addActionButton(buttons, "Teach it this", () => send("TEACH_ROBOT", { payload: { moment: moment.id, verdict, deed: lesson.deed, when: conditions() } }));
    addActionButton(buttons, "Back", () => { lesson = null; draw(); }, "secondary");
    root.append(list, buttons);
    retell();
  }

  // The field at the table. It is there from the beginning of every game against the robot.

  const IN_GAME = "robot-writing-game", AWAY = "robot-line-away";
  const line = make("section", "teach-line"), field = make("textarea"), said = make("small"), keepIt = make("button", "decision-button", "Keep it"), away = make("button", "teach-away", "Hide");
  /** The moment the owner began to write about; undefined until the server has told what it is. */
  let about, waits = false, keeping = false;
  const kept = key => { try { return localStorage.getItem(key) || ""; } catch { return ""; } };
  const keep = (key, value) => { try { if (value) localStorage.setItem(key, value); else localStorage.removeItem(key); } catch { /* The browser does not keep anything. */ } };

  Object.assign(line, { hidden: true });
  Object.assign(field, { id: "teach-line-text", maxLength: 3000, rows: 2, value: kept(IN_GAME) });
  field.setAttribute("aria-label", "Advice for your robot, in your own words");
  said.setAttribute("role", "status");
  keepIt.type = away.type = "button";
  const lineButtons = make("div");
  lineButtons.append(keepIt, said, away);
  line.append(field, lineButtons);
  $("game").append(line);

  /** The robot waits while its owner writes. What it sees meanwhile is not shown. */
  function wait(on) {
    if (dialog || waits === on) return;
    waits = on;
    quiet = !on;
    send("MY_ROBOT", { payload: { looking: on } });
  }

  function drawLine() {
    const gone = Boolean(kept(AWAY));
    line.classList.toggle("away", gone);
    field.hidden = gone;
    field.placeholder = `Tell ${robot()} something. It waits while you write.`;
    keepIt.hidden = gone || !field.value.trim();
    away.textContent = gone ? `Write to ${robot()}` : "Hide";
  }

  field.addEventListener("input", () => {
    keep(IN_GAME, field.value);
    said.textContent = "";
    if (!field.value.trim()) about = undefined;
    wait(Boolean(field.value.trim()));
    drawLine();
  });
  field.addEventListener("blur", () => { if (!keeping) setTimeout(() => { if (!keeping && document.activeElement !== field) wait(false); }, 300); });
  field.addEventListener("keydown", event => {
    if (event.key === "Enter" && (event.ctrlKey || event.metaKey)) { event.preventDefault(); keepLine(); }
    if (event.key === "Escape") field.blur();
  });
  function keepLine() {
    if (!field.value.trim() || keeping) return;
    keeping = true;
    send("NOTE_ROBOT", { payload: { moment: about, text: field.value } });
  }
  keepIt.addEventListener("click", keepLine);
  away.addEventListener("click", () => {
    const shown = Boolean(kept(AWAY));
    keep(AWAY, shown ? "" : "yes");
    drawLine();
    if (shown) field.focus();
  });

  /** After the server has answered. @param noted whether there is a new note */
  function lineAnswered(noted) {
    if (waits && about === undefined) about = school.moments[0]?.id;
    if (!keeping || !noted) return;
    keeping = false;
    about = undefined;
    field.value = "";
    keep(IN_GAME, "");
    said.textContent = "Kept.";
    setTimeout(() => { said.textContent = ""; }, 4000);
    // The first answer to a note still counts as looking.
    wait(false);
    drawLine();
  }

  // From the server

  function received(message) {
    const before = school;
    school = message.payload;
    lineAnswered(Boolean(before) && school.notes.length > before.notes.length);
    if (quiet) { quiet = false; return; }
    if (!$("robot-page").hidden) drawPage(advising && Boolean(before) && school.notes.length > before.notes.length);
    advising = false;
    if (!dialog) return;
    const learned = before && lesson && school.lessons.length > before.lessons.length, noted = before && school.notes.length > before.notes.length;
    if (learned) lesson = null;
    draw(learned ? `It has learned this: ${lessonText(school.lessons[0])}` : noted ? "The note is kept." : "");
  }

  function refused(message) {
    if (keeping) {
      keeping = false;
      // The moment can be too long ago. The words are kept anyway.
      if (about) { about = undefined; waits = false; keepLine(); } else said.textContent = message.message || "It could not be kept.";
      return;
    }
    if (!dialog) return;
    const line = dialog.querySelector(".teach-told") || dialog.querySelector("p");
    if (line) line.textContent = message.message || "The server refused that.";
  }

  /** Called with everything the lobby says. */
  function lobby(news) {
    $("robot-link").hidden = !news.ownRobot;
    shown(state.view, news.ownRobot);
  }

  /** The result can also be written about. */
  function shown(view, name) {
    button.hidden = line.hidden = !isAgainstIt(view, name);
    if (!line.hidden) drawLine();
  }

  const isAgainstIt = (view, name) => Boolean(name && view?.players[1].name === name);

  const button = make("button", "decision-button secondary", "Teach your robot");
  Object.assign(button, { type: "button", id: "teach-button", hidden: true, title: "See what your robot has chosen, with its hand, and tell it what to do. It waits while you look" });
  button.addEventListener("click", open);
  $("concede-button").before(button);

  return { received, refused, lobby, drawn: view => shown(view, robot()), ask: () => send("MY_ROBOT", { payload: { looking: false } }) };
})();
