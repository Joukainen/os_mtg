// Everything that has happened in the game, with the newest first. It only knows what the server has told this player.
// Uses $ and shownName from the other files.

window.gameLog = (() => {
  const KEPT = "game-log";
  /** The game that the lines are about. They are kept in this tab, since a page that is loaded again only gets the table and not what happened. */
  let game = null, lines = [];

  /** Everything this player can see by name. What a card is called now counts more than what it was called before. */
  function namesIn(view, previous) {
    const names = new Map();
    for (const table of [previous, view]) {
      if (!table) continue;
      const cards = [...table.hand || [], ...(table.players || []).flatMap(player => [...player.battlefield || [], ...player.graveyard || [], ...player.exile || [], ...player.revealed || []]),
        ...(table.stack || []).map(item => item.card)];
      for (const card of cards) if (card?.id && card.name) names.set(card.id, card);
      for (const item of table.stack || []) if (item.card?.name) names.set(item.id, item.card);
    }
    return names;
  }

  const listOf = names => names.length > 3 ? `${names.length} cards` : names.length > 1 ? `${names.slice(0, -1).join(", ")} and ${names.at(-1)}` : names[0];

  /** What happened in one update, in order: [text, whether it is this player's]. A trigger is not told: it lies on the stack, and what it does has its own line. */
  function linesFor(events, view, previous) {
    const cards = namesIn(view, previous), told = [], add = (text, player) => told.push([text, player === view.you]);
    const who = (id, start = true) => id === view.you ? start ? "You" : "you" : shownName(view.players.find(player => player.id === id) || view.players[1]);
    const isPlayer = id => view.players.some(player => player.id === id);
    const nameOf = id => cards.get(id)?.name || "a card", nameAtStart = id => cards.get(id)?.name || "A card", what = id => isPlayer(id) ? who(id, false) : nameOf(id);
    const aimedAt = event => event.targetId && event.targetId !== event.cardId ? ` on ${what(event.targetId)}` : "";
    /** What was countered: a spell, or only an ability of this card. */
    const isAbility = id => { const lay = (previous?.stack || []).filter(item => item.card?.id === id); return lay.length > 0 && lay.every(item => /ABILITY/.test(item.kind)); };
    const isOut = id => view.players.some(player => (player.battlefield || []).some(card => card.id === id));
    /** Why a card was lost: what has just resolved, if it was one thing alone. City in a Bottle, for one, does it without anybody having played anything. */
    const causes = [...new Set(events.filter(event => /^(SPELL|ABILITY)_RESOLVED$/.test(event.type)).map(event => event.cardId))];
    const because = lost => causes.length === 1 && cards.get(causes[0])?.name && !lost.some(event => event.cardId === causes[0]) && !events.some(event => event.type === "DAMAGE_DEALT" && event.cardId !== causes[0]) ? ` because of ${nameOf(causes[0])}` : "";
    /** Puts what belongs together on one line, where the first of them was. */
    const together = (list, key, write) => {
      const groups = new Map();
      for (const event of list) groups.set(key(event), [...groups.get(key(event)) || [], event]);
      groups.forEach(write);
    };
    if (view.dice && !previous?.dice) for (const roll of view.dice.rolls) add(window.dice.wordsFor(view, roll), view.dice.winner);
    if (view.dice?.beginner && !previous?.dice?.beginner) add(`${who(view.dice.winner)} chose to ${view.dice.beginner === view.dice.winner ? "play" : "draw"} first`, view.dice.winner);
    const done = new Set(), all = type => events.filter(event => event.type === type), damage = new Map();
    const cast = new Set(all("SPELL_CAST").map(event => event.cardId));
    for (const event of events) {
      const { type, playerId, cardId } = event;
      if (type === "LAND_PLAYED") add(`${who(playerId)} played ${nameOf(cardId)}`, playerId);
      else if (type === "SPELL_CAST") add(`${who(playerId)} cast ${copiedBy(cards.get(cardId) || {}) || nameOf(cardId)}${aimedAt(event)}`, playerId);
      else if (type === "SPELL_COUNTERED") add(`${isAbility(cardId) || isOut(cardId) ? `The ability of ${nameOf(cardId)}` : nameAtStart(cardId)} was countered`, playerId);
      else if (type === "SPELL_DID_NOT_RESOLVE") add(`${nameAtStart(cardId)} did not resolve`, playerId);
      else if (type === "ABILITY_ACTIVATED") add(`${who(playerId)} used ${nameOf(cardId)}${aimedAt(event)}`, playerId);
      else if (type === "COIN_FLIPPED") add(`${who(playerId)} ${event.amount ? "won" : "lost"} a coin flip`, playerId);
      else if (type === "CARD_REVEALED") add(`${who(playerId)} revealed ${event.name || nameOf(cardId)}`, playerId);
      else if (type === "TURNED_FACE_UP") add(`${event.name || nameOf(cardId)} was turned face up`, playerId);
      else if (type === "LIBRARY_SHUFFLED" && previous?.phase === "PLAYING") add(`${who(playerId)} shuffled`, playerId);
      else if (type === "HAND_AND_GRAVEYARD_SHUFFLED") add(`${who(playerId)} shuffled hand and graveyard into the library`, playerId);
      else if (type === "MULLIGAN_DECLARED") add(`${who(playerId)} took a mulligan`, playerId);
      else if (type === "HAND_KEPT") add(`${who(playerId)} kept the hand`, playerId);
      else if (type === "SUBGAME_BEGAN") add("A subgame began", playerId);
      else if (type === "SUBGAME_ENDED") add("The subgame ended", playerId);
      else if (type === "PLAYER_LOST") add(`${who(playerId)} lost the game`, playerId);
      else if (type === "MANA_REPEATED") add(`${who(playerId)} made ${event.amount} mana with ${nameOf(cardId)}`, playerId);
      else if (type === "MANA_BURNED") {
        damage.set(playerId, (damage.get(playerId) || 0) + event.amount);
        add(`${who(playerId)} lost ${event.amount} life to mana burn`, playerId);
      } else if (type === "LIFE_CHANGED") {
        // Damage and mana burn have their own lines.
        const change = event.amount + (damage.get(playerId) || 0);
        if (change) add(`${who(playerId)} ${change > 0 ? "gained" : "lost"} ${Math.abs(change)} life`, playerId);
      } else if (done.has(type)) continue;
      else if (type === "ATTACKER_DECLARED") add(`${who(playerId)} attacked with ${listOf(all(type).map(other => nameOf(other.cardId))).replace("cards", "creatures")}`, playerId);
      else if (type === "BLOCKER_DECLARED") {
        together(all(type), other => other.targetId, (blockers, attacker) => add(`${who(playerId)} blocked ${nameOf(attacker)} with ${listOf(blockers.map(other => nameOf(other.cardId))).replace("cards", "creatures")}`, playerId));
      } else if (type === "DAMAGE_DEALT") {
        together(all(type), other => other.targetId, (hits, target) => {
          const sum = hits.reduce((total, hit) => total + hit.amount, 0), sources = [...new Set(hits.map(hit => hit.cardId))].map(nameOf);
          if (!sum) return;
          if (isPlayer(target)) damage.set(target, (damage.get(target) || 0) + sum);
          add(`${isPlayer(target) ? who(target) : nameAtStart(target)} took ${sum} damage from ${listOf(sources)}`, target);
        });
      } else if (type === "CARD_DRAWN") {
        // The card for the turn is not worth a line.
        together(all(type), other => other.playerId, (drawn, player) => {
          if (previous?.phase === "PLAYING" && !(drawn.length === 1 && player === view.activePlayer && events.some(other => other.type === "STEP_BEGAN" && other.step === "DRAW"))) add(`${who(player)} drew ${drawn.length === 1 ? "a card" : `${drawn.length} cards`}`, player);
        });
      } else if (type === "CARD_MOVED") {
        const known = all(type).filter(other => other.cardId && !cast.has(other.cardId)), from = (zone, to) => known.filter(other => other.from === zone && other.to === to);
        const say = (list, write) => together(list, other => other.playerId, (moved, player) => add(write(moved.map(other => nameOf(other.cardId)), player, moved), player));
        const isCreature = other => /\bCreature\b/.test(cards.get(other.cardId)?.typeLine || ""), gone = from("BATTLEFIELD", "GRAVEYARD");
        say(from("HAND", "GRAVEYARD"), (names, player) => `${who(player)} discarded ${listOf(names)}`);
        say(gone.filter(isCreature), (names, player, moved) => `${listOf(names)} died${because(moved)}`);
        say(gone.filter(other => !isCreature(other)), (names, player, moved) => `${listOf(names)} went to the graveyard${because(moved)}`);
        const wasAway = new Set((previous?.players || []).flatMap(player => player.exile || []).filter(isPhasedOut).map(card => card.id)), away = other => isPhasedOut(cards.get(other.cardId));
        say(from("BATTLEFIELD", "EXILE").filter(away), names => `${listOf(names)} phased out`);
        say(from("EXILE", "BATTLEFIELD").filter(other => wasAway.has(other.cardId)), names => `${listOf(names)} phased in`);
        say(from("BATTLEFIELD", "EXILE").filter(other => !away(other)), (names, player, moved) => `${listOf(names)} ${names.length > 1 ? "were" : "was"} exiled${because(moved)}`);
        say(from("BATTLEFIELD", "HAND"), (names, player, moved) => `${listOf(names)} went back to the hand${because(moved)}`);
        say(from("GRAVEYARD", "BATTLEFIELD"), names => `${listOf(names)} came back from the graveyard`);
        say(from("GRAVEYARD", "HAND"), names => `${listOf(names)} went from the graveyard to the hand`);
      }
      done.add(type);
    }
    // A permanent that has become a copy has a new name, and nothing else tells where it came from.
    const inPlay = table => (table?.players || []).flatMap(player => player.battlefield || []), before = new Map(inPlay(previous).map(card => [card.id, card]));
    if (previous) for (const card of inPlay(view)) {
      const old = before.get(card.id);
      if (copiedBy(card) && old?.name !== card.name) add(`${copiedBy(card)} became a copy of ${card.name}`, card.controllerId);
      else if (!old && copiesNothing(card)) add(`${card.name} did not copy anything`, card.controllerId);
    }
    return told;
  }

  function heard(events, view, previous) {
    if (view.gameId !== game) {
      let kept = null;
      try { kept = JSON.parse(sessionStorage.getItem(KEPT)); } catch { }
      game = view.gameId;
      lines = kept?.game === game && Array.isArray(kept.lines) ? kept.lines : [];
      $("game-log-lines").replaceChildren();
      draw(lines, false);
    }
    const told = linesFor(events, view, previous);
    if (!told.length) return;
    lines = [...lines, ...told];
    try { sessionStorage.setItem(KEPT, JSON.stringify({ game, lines })); } catch { }
    draw(told, true);
  }

  /** Puts the new lines at the top. Whoever has scrolled down to read goes on reading the same lines. */
  function draw(added, fresh) {
    const list = $("game-log-lines"), read = list.scrollTop, height = list.scrollHeight;
    $("game-log").hidden = !lines.length;
    list.querySelectorAll(".fresh").forEach(line => line.classList.remove("fresh"));
    list.prepend(...added.map(([text, mine]) => Object.assign(document.createElement("li"), { textContent: text, className: `${mine ? "mine" : "theirs"}${fresh ? " fresh" : ""}` })).reverse());
    list.scrollTop = read ? read + list.scrollHeight - height : 0;
  }

  return { heard };
})();
