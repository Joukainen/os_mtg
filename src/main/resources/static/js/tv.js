// The channel at /tv. It shows one frame after the other from the server, and nothing can be clicked.
// Televisions have old browsers, so this file does without the newest JavaScript.
(function () {
  "use strict";
  const $ = id => document.getElementById(id);
  const tables = ["bayou", "tundra", "savannah", "tropical-island", "badlands", "underground-sea", "plateau", "scrubland", "taiga", "volcanic-island"];
  const steps = [["UPKEEP", "Upkeep"], ["DRAW", "Draw"], ["PRECOMBAT_MAIN", "Main"], ["BEGIN_COMBAT", "Combat"], ["DECLARE_ATTACKERS", "Attack"], ["DECLARE_BLOCKERS", "Block"],
    ["COMBAT_DAMAGE", "Damage"], ["POSTCOMBAT_MAIN", "Second main"], ["END_STEP", "End"]];
  const lands = {
    Tundra: ["tundra", "54% 18%"], Savannah: ["savannah", "0% 12%"], "Tropical Island": ["tropical-throne", "88% 6%"], Badlands: ["badlands-dusk", "10% 4%"], Bayou: ["bayou", "14% 42%"],
    "Volcanic Island": ["volcanic-serpent", "5% 0%"], "Underground Sea": ["underground-ship", "80% 14%"], Plateau: ["plateau", "4% 0%"], Scrubland: ["scrubland", "9% 0%"], Taiga: ["taiga", "18% 0%"]
  };
  const basics = {
    Plains: [["plains-1", "21% 50%"], ["plains-2", "11% 50%"], ["plains-winter", "2% 50%"]], Swamp: [["swamp-2", "10% 50%"], ["swamp-1", "3% 50%"], ["swamp-winter", "0% 50%"]],
    Island: [["island-2", "2% 50%"], ["island-1", "2% 50%"], ["island-falls", "43% 50%"], ["island-winter", "0% 50%"]], Mountain: [["mountain-1", "18% 50%"], ["mountain-winter", "0% 50%"]], Forest: [["forest-1", "28% 50%"], ["forest-2", "14% 50%"], ["forest-winter", "95% 50%"]]
  };
  const paintings = { W: ["savannah", "tundra"], U: ["tropical-island", "tundra"], B: ["bayou"], R: ["badlands"], G: ["bayou", "savannah", "tropical-island"], "": ["tundra", "badlands", "savannah"] };
  const places = ["0% 10%", "18% 22%", "36% 8%", "54% 20%", "70% 12%", "86% 24%", "100% 14%", "100% 90%", "0% 88%"];
  const SHOWN_LINES = 5;

  let queue = [], last = null, asking = false, shown = null, game = null, lines = [];
  /** Every card that has been seen in this game, by id. */
  let cards = {};

  function numberOf(name) {
    let number = 7;
    for (const letter of name) number = (number * 31 + letter.codePointAt(0)) >>> 0;
    return number;
  }

  const isA = (card, type) => (card.typeLine || "").indexOf(type) >= 0;
  const isLand = card => isA(card, "Land") && !isA(card, "Creature");
  const isMana = card => isLand(card) || !isA(card, "Creature") && isA(card, "Artifact") && /\{T\}[^\n:]*: Add /.test(card.rulesText || "");

  function frameOf(card) {
    let colors = card.colors || [];
    if (isA(card, "Land")) {
      colors = [];
      (card.rulesText || "").split("\n").forEach(line => {
        const made = /Add ([^.]*)/.exec(line);
        if (made) (made[1].match(/\{[WUBRG]\}/g) || []).forEach(symbol => { if (colors.indexOf(symbol[1]) < 0) colors.push(symbol[1]); });
      });
    }
    if (colors.length > 2) return ["gold", "gold"];
    if (!colors.length) return isA(card, "Land") ? ["land", "land"] : ["artifact", "artifact"];
    return [colors[0], colors[colors.length - 1]];
  }

  function add(parent, tag, className, text) {
    const element = document.createElement(tag);
    if (className) element.className = className;
    if (text !== undefined) element.textContent = text;
    parent.appendChild(element);
    return element;
  }

  function drawCard(card, large) {
    const element = document.createElement("div"), frame = frameOf(card), number = numberOf(card.name), choices = paintings[(card.colors || [])[0] || ""];
    const versions = basics[card.name], art = versions ? versions[numberOf(card.id || "") % versions.length] : lands[card.name] || [choices[number % choices.length], places[number % places.length]];
    element.className = "card frame-" + frame[0] + " to-" + frame[1];
    add(element, "span", "name", card.name);
    const picture = add(element, "span", "art");
    picture.style.backgroundImage = "url(\"/img/battlefields/" + art[0] + "-small.jpg\")";
    picture.style.backgroundPosition = art[1];
    if (versions) picture.style.backgroundSize = "cover";
    if (large) {
      add(element, "span", "type", card.typeLine);
      add(element, "span", "rules", card.rulesText || "");
    }
    if (card.power !== null && card.power !== undefined) add(element, "span", "stats", card.power + "/" + card.toughness);
    const counters = Object.keys(card.counters || {}).filter(kind => kind.indexOf(":") < 0).map(kind => card.counters[kind] + " × " + kind.split("_").join(" "));
    if (counters.length && !large) add(element, "span", "counters", counters.join(", "));
    return element;
  }

  /** The cards of a row lie closer when there are many of them. What enchants a card lies halfway under it. */
  function drawRow(row, list, view) {
    const fighting = {};
    (view.attacks || []).forEach(attack => { fighting[attack.attackerId] = true; attack.blockers.forEach(id => { fighting[id] = true; }); });
    row.textContent = "";
    list.forEach(card => {
      const element = drawCard(card, false);
      if (card.tapped) element.classList.add(isMana(card) ? "half-turn" : "tapped");
      if (fighting[card.id]) element.classList.add("fighting");
      if (card.under) element.classList.add("under");
      row.appendChild(element);
    });
    const elements = row.children, first = elements[0];
    if (!first) return;
    const wide = first.offsetWidth, gap = wide * 0.08, room = row.clientWidth - wide * 1.3, step = elements.length > 1 ? Math.min(wide + gap, room / (elements.length - 1)) : 0;
    for (let each = 1; each < elements.length; each++) {
      const under = elements[each - 1].classList.contains("under");
      elements[each].style.marginLeft = Math.min(step, under ? wide * 0.5 : step) - wide + "px";
      elements[each].style.zIndex = each;
    }
  }

  /** The permanents on one side, with what enchants them just before them. */
  function sideOf(view, index) {
    const all = view.players[0].battlefield.concat(view.players[1].battlefield), exists = {}, side = [];
    all.forEach(card => { exists[card.id] = true; });
    const lay = (card, under) => {
      all.forEach(other => { if (other.attachedTo === card.id) lay(other, true); });
      side.push(Object.assign({}, card, { under }));
    };
    view.players[index].battlefield.forEach(card => { if (!exists[card.attachedTo]) lay(card, false); });
    // A card and what enchants it stay in the same row.
    let row = null;
    for (let each = side.length - 1; each >= 0; each--) {
      if (!side[each].under) row = isMana(side[each]) ? "lands" : "front";
      side[each].row = row;
    }
    return side;
  }

  function namesOf(list) {
    if (list.length > 3) return list.length + " cards";
    return list.length > 1 ? list.slice(0, -1).join(", ") + " and " + list[list.length - 1] : list[0];
  }

  /** What has happened, in words. */
  function tell(frame) {
    const view = frame.view, told = [], seen = {};
    const player = id => { const found = view.players.filter(each => each.id === id)[0]; return found ? shortName(found.name) : null; };
    const what = id => player(id) || cards[id] && cards[id].name || "a card";
    const on = event => event.targetId && event.targetId !== event.cardId ? " on " + what(event.targetId) : "";
    const all = (type, filter) => frame.events.filter(event => event.type === type && (!filter || filter(event)));
    frame.events.forEach(event => {
      const type = event.type, who = player(event.playerId);
      if (type === "LAND_PLAYED") told.push(who + " plays " + what(event.cardId));
      else if (type === "SPELL_CAST") told.push(who + " casts " + what(event.cardId) + on(event));
      else if (type === "ABILITY_ACTIVATED") told.push(who + " uses " + what(event.cardId) + on(event));
      else if (type === "SPELL_COUNTERED") told.push(what(event.cardId) + " is countered");
      else if (type === "MULLIGAN_DECLARED") told.push(who + " takes a mulligan");
      else if (type === "HAND_KEPT") told.push(who + " keeps the hand");
      else if (type === "MANA_REPEATED") told.push(who + " makes " + event.amount + " mana with " + what(event.cardId));
      else if (type === "LIFE_CHANGED") told.push(who + (event.amount > 0 ? " gains " : " loses ") + Math.abs(event.amount) + " life");
      else if (type === "ATTACKER_DECLARED" && !seen[type]) told.push(who + " attacks with " + namesOf(all(type).map(each => what(each.cardId))));
      else if (type === "BLOCKER_DECLARED" && !seen[type]) told.push(who + " blocks with " + namesOf(all(type).map(each => what(each.cardId))));
      else if (type === "CARD_MOVED" && event.from === "BATTLEFIELD" && event.to === "GRAVEYARD") told.push(what(event.cardId) + (cards[event.cardId] && isA(cards[event.cardId], "Creature") ? " dies" : " goes to the graveyard"));
      seen[type] = true;
    });
    return told;
  }

  /** Which deck beats which. A row tells how often its deck has won against the one in each column. */
  function showResults(results) {
    const root = $("results"), decks = results.decks, sum = list => list.reduce((total, each) => total + each, 0);
    const won = decks.map((deck, index) => sum(results.wins[index])), lost = decks.map((deck, index) => sum(results.wins.map(row => row[index])));
    const rate = index => won[index] + lost[index] ? won[index] / (won[index] + lost[index]) : 0;
    const percent = (wins, losses) => wins + losses ? Math.round(100 * wins / (wins + losses)) + " %" : "–";
    const order = decks.map((deck, index) => index).sort((one, other) => rate(other) - rate(one));
    root.textContent = "";
    add(root, "h2", "", "Which deck beats which");
    add(root, "img", "").src = "/img/os-logo.png";
    const table = add(root, "table"), head = add(add(table, "thead"), "tr"), body = add(table, "tbody");
    add(head, "th", "", "");
    order.forEach((index, place) => add(head, "th", "", "vs " + (place + 1)));
    add(head, "th", "", "All");
    order.forEach((row, place) => {
      const line = add(body, "tr");
      add(line, "th", "", place + 1 + ". " + decks[row]);
      order.forEach(column => {
        const wins = results.wins[row][column], losses = results.wins[column][row], cell = add(line, "td", row === column ? "same" : wins > losses ? "ahead" : "", row === column ? "" : percent(wins, losses));
        if (row !== column) add(cell, "small", "", wins + "–" + losses);
      });
      add(line, "td", "all", percent(won[row], lost[row]));
    });
    add(root, "p", "", results.games + (results.games === 1 ? " game" : " games") + " so far. Robots play by simple rules of thumb, so a deck that is hard to play does worse here than with its owner."
      + (decks.some(deck => deck.indexOf("Spellslingerx13: ") === 0) ? " Spellslingerx13 is a robot that has got advice from the owner of its deck." : ""));
    root.hidden = false;
    $("message").hidden = true;
  }

  const shortName = name => name.replace(/^Robot /, "");

  function show(frame) {
    if (frame.results) { showResults(frame.results); shown = frame; return; }
    $("results").hidden = true;
    const view = frame.view, before = shown && shown.view && shown.view.gameId === view.gameId ? shown.view : null;
    if (view.gameId !== game) {
      game = view.gameId;
      cards = {};
      lines = [];
      $("screen").setAttribute("data-table", tables[numberOf(game) % tables.length]);
    }
    const learn = card => { if (card && card.id) cards[card.id] = card; };
    frame.hands.forEach(hand => hand.forEach(learn));
    view.players.forEach(player => [player.battlefield, player.graveyard, player.exile].forEach(pile => pile.forEach(learn)));
    view.stack.forEach(item => { learn(item.card); if (item.card) cards[item.id] = item.card; });

    [0, 1].forEach(index => {
      const player = view.players[index], side = sideOf(view, index), panel = $("player-" + index), life = panel.querySelector(".life");
      drawRow($("hand-" + index), frame.hands[index], view);
      drawRow($("lands-" + index), side.filter(card => card.row === "lands"), view);
      drawRow($("front-" + index), side.filter(card => card.row === "front"), view);
      panel.querySelector("h2").textContent = shortName(player.name);
      panel.querySelector(".deck").textContent = frame.decks[index].replace(/^Spellslingerx13: /, "");
      panel.querySelector(".counts").textContent = player.librarySize + " in library, " + player.graveyard.length + " in graveyard" + (player.poison ? ", " + player.poison + " poison" : "");
      panel.classList.toggle("active", view.phase === "PLAYING" && view.activePlayer === player.id);
      life.textContent = player.life;
      life.classList.remove("hit", "healed");
      if (before && before.players[index].life !== player.life) {
        void life.offsetWidth;
        life.classList.add(before.players[index].life > player.life ? "hit" : "healed");
      }
    });

    $("turn").textContent = view.phase === "OPENING_HANDS" ? "Opening hands" : "Turn " + view.turn;
    $("steps").textContent = "";
    steps.forEach(step => add($("steps"), "li", view.phase === "PLAYING" && step[0] === view.step ? "current" : "", step[1]));

    const top = view.stack[view.stack.length - 1], land = frame.events.filter(event => event.type === "LAND_PLAYED")[0], spotlight = top && top.card || land && cards[land.cardId];
    $("spotlight").textContent = "";
    if (spotlight) $("spotlight").appendChild(drawCard(spotlight, true));

    const told = tell(frame);
    lines = lines.concat(told).slice(-SHOWN_LINES);
    $("lines").textContent = "";
    lines.forEach((line, index) => add($("lines"), "li", index >= lines.length - told.length ? "fresh" : "", line));

    const winner = view.players.filter(player => player.id === view.winner)[0], over = view.phase === "FINISHED";
    $("message").hidden = !over;
    if (over) $("message").textContent = (winner ? shortName(winner.name) + " wins with " + frame.decks[view.players.indexOf(winner)] : "A draw");
    shown = frame;
  }

  function next() {
    // A screen that has been asleep does not play everything it has missed.
    if (queue.length > 15) queue = queue.slice(-3);
    const frame = queue.shift();
    if (!frame) { window.setTimeout(next, 300); return; }
    try { show(frame); } catch (failure) { console.error(failure); }
    window.setTimeout(next, queue.length > 6 ? frame.millis * 0.7 : frame.millis);
  }

  function ask() {
    if (asking || queue.length > 6) return;
    asking = true;
    fetch("/api/tv" + (last === null ? "" : "?after=" + last), { cache: "no-store" }).then(answer => {
      if (answer.status === 404) throw new Error("off");
      return answer.json();
    }).then(answer => {
      answer.frames.forEach(frame => { queue.push(frame); last = frame.number; });
      if (!shown && !queue.length) message("The robots are shuffling");
      asking = false;
    }).catch(failure => {
      if (!queue.length) message(failure.message === "off" ? "There is no program right now" : "Waiting for the server");
      asking = false;
    });
  }

  function message(text) {
    $("message").hidden = false;
    $("message").textContent = text;
  }

  window.addEventListener("resize", () => { if (shown) show(Object.assign({}, shown, { events: [] })); });
  window.setInterval(ask, 1500);
  ask();
  next();
})();
