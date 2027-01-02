// The painted table: the project's own battlefield paintings behind the game, cards in the colours of their mana,
// and everything on one screen. It is only a look. It reads the view the server sent and never changes the game.

const paintedTables = { bayou: "Bayou", tundra: "Tundra", savannah: "Savannah", "tropical-island": "Tropical Island", badlands: "Badlands", "underground-sea": "Underground Sea", plateau: "Plateau", scrubland: "Scrubland", taiga: "Taiga", "volcanic-island": "Volcanic Island", "factory-forest": "Factory and Forest" };

/** Some opponents have a table of their own: the picture of the player, the table, and its name. It lies there while you play against them. */
const homeTables = { thegridprotector: ["grid-hall", "The Grid hall"] };

/** Where to look in a painting for a card: the painting and the place, as background-position. */
const paintedLands = {
  Tundra: ["tundra", "54% 18%"], Savannah: ["savannah", "0% 12%"], "Tropical Island": ["tropical-throne", "88% 6%"], Badlands: ["badlands-dusk", "10% 4%"], Bayou: ["bayou", "14% 42%"],
  "Volcanic Island": ["volcanic-serpent", "5% 0%"], "Underground Sea": ["underground-ship", "80% 14%"], Plateau: ["plateau", "4% 0%"], Scrubland: ["scrubland", "9% 0%"], Taiga: ["taiga", "18% 0%"]
};
/** The basic lands have paintings of their own, and more than one, so that the same land can look different from card to card. Each shows the whole height of its painting. */
const paintedBasics = {
  Plains: [["plains-1", "21% 50%"], ["plains-2", "11% 50%"], ["plains-winter", "2% 50%"]], Swamp: [["swamp-2", "10% 50%"], ["swamp-1", "3% 50%"], ["swamp-winter", "0% 50%"]],
  Island: [["island-2", "2% 50%"], ["island-1", "2% 50%"], ["island-falls", "43% 50%"], ["island-winter", "0% 50%"]], Mountain: [["mountain-1", "18% 50%"], ["mountain-winter", "0% 50%"]], Forest: [["forest-1", "28% 50%"], ["forest-2", "14% 50%"], ["forest-winter", "95% 50%"]]
};
/** The other cards that have a painting of their own, in img/cards, and which part of it to show. */
const paintedCards = {
  "Alabaster Potion": ["alabaster-potion", "50% 45%"],
  "Ali from Cairo": ["ali-from-cairo", "54% 50%"],
  "Ancestral Recall": ["ancestral-recall", "50% 45%"],
  "Animate Dead": ["animate-dead", "50% 45%"],
  "Ankh of Mishra": ["ankh-of-mishra", "50% 45%"],
  "Argothian Pixies": ["argothian-pixies", "60% 50%"],
  "Armageddon": ["armageddon", "50% 45%"],
  "Atog": ["atog", "50% 45%"],
  "Balance": ["balance", "50% 45%"],
  "Ball Lightning": ["ball-lightning", "50% 45%"],
  "Basalt Monolith": ["basalt-monolith", "6% 45%"],
  "Bazaar of Baghdad": ["bazaar-of-baghdad", "50% 45%"],
  "Berserk": ["berserk", "50% 45%"],
  "Birds of Paradise": ["birds-of-paradise", "50% 45%"],
  "Black Knight": ["black-knight", "50% 45%"],
  "Black Lotus": ["black-lotus", "50% 45%"],
  "Black Vise": ["black-vise", "50% 45%"],
  "Blood Moon": ["blood-moon", "50% 45%"],
  "Blue Elemental Blast": ["blue-elemental-blast", "50% 45%"],
  "Boomerang": ["boomerang", "50% 45%"],
  "Braingeyser": ["braingeyser", "50% 45%"],
  "Breeding Pit": ["breeding-pit", "50% 45%"],
  "Candelabra of Tawnos": ["candelabra-of-tawnos", "33% 50%"],
  "Chain Lightning": ["chain-lightning", "50% 45%"],
  "Channel": ["channel", "50% 45%"],
  "Chaos Orb": ["chaos-orb", "50% 45%"],
  "Circle of Protection: Red": ["circle-of-protection-red", "50% 45%"],
  "City in a Bottle": ["city-in-a-bottle", "50% 45%"],
  "City of Brass": ["city-of-brass", "50% 45%"],
  "Clay Statue": ["clay-statue", "50% 45%"],
  "Colossus of Sardia": ["colossus-of-sardia", "51% 45%"],
  "Control Magic": ["control-magic", "50% 45%"],
  "Copper Tablet": ["copper-tablet", "50% 45%"],
  "Copy Artifact": ["copy-artifact", "50% 45%"],
  "Counterspell": ["counterspell", "50% 45%"],
  "Dark Ritual": ["dark-ritual", "50% 45%"],
  "Demonic Tutor": ["demonic-tutor", "50% 45%"],
  "Diamond Valley": ["diamond-valley", "42% 50%"],
  "Disenchant": ["disenchant", "50% 45%"],
  "Disrupting Scepter": ["disrupting-scepter", "50% 45%"],
  "Divine Offering": ["divine-offering", "50% 45%"],
  "Drain Life": ["drain-life", "50% 45%"],
  "Earthquake": ["earthquake", "50% 45%"],
  "Erhnam Djinn": ["erhnam-djinn", "50% 45%"],
  "Fallen Angel": ["fallen-angel", "45% 50%"],
  "Fastbond": ["fastbond", "50% 50%"],
  "Fellwar Stone": ["fellwar-stone", "50% 45%"],
  "Fireball": ["fireball", "50% 45%"],
  "Flash Counter": ["flash-counter", "50% 45%"],
  "Flying Men": ["flying-men", "50% 45%"],
  "Force of Nature": ["force-of-nature", "48% 50%"],
  "Forcefield": ["forcefield", "60% 45%"],
  "Fork": ["fork", "70% 45%"],
  "Gate to Phyrexia": ["gate-to-phyrexia", "50% 45%"],
  "Giant Growth": ["giant-growth", "18% 45%"],
  "Gloom": ["gloom", "50% 45%"],
  "Goblin King": ["goblin-king", "46% 45%"],
  "Golgothian Sylex": ["golgothian-sylex", "66% 50%"],
  "Guardian Beast": ["guardian-beast", "50% 45%"],
  "Hellfire": ["hellfire", "50% 50%"],
  "Howling Mine": ["howling-mine", "50% 45%"],
  "Hurkyl's Recall": ["hurkyls-recall", "50% 45%"],
  "Hypnotic Specter": ["hypnotic-specter", "50% 45%"],
  "Icy Manipulator": ["icy-manipulator", "50% 45%"],
  "Ivory Tower": ["ivory-tower", "57% 45%"],
  "Jalum Tome": ["jalum-tome", "55% 50%"],
  "Jayemdae Tome": ["jayemdae-tome", "50% 45%"],
  "Juggernaut": ["juggernaut", "50% 45%"],
  "Juzám Djinn": ["juzam-djinn", "50% 45%"],
  "Karakas": ["karakas", "53% 50%"],
  "Khabál Ghoul": ["khabal-ghoul", "50% 45%"],
  "King Suleiman": ["king-suleiman", "50% 45%"],
  "Kird Ape": ["kird-ape", "49% 45%"],
  "Land Tax": ["land-tax", "46% 45%"],
  "Library of Alexandria": ["library-of-alexandria", "50% 45%"],
  "Lightning Bolt": ["lightning-bolt", "50% 45%"],
  "Llanowar Elves": ["llanowar-elves", "52% 45%"],
  "Lord of the Pit": ["lord-of-the-pit", "70% 50%"],
  "Mahamoti Djinn": ["mahamoti-djinn", "52% 45%"],
  "Mana Drain": ["mana-drain", "50% 45%"],
  "Mana Vault": ["mana-vault", "50% 45%"],
  "Maze of Ith": ["maze-of-ith", "50% 45%"],
  "Millstone": ["millstone", "50% 45%"],
  "Mind Twist": ["mind-twist", "50% 45%"],
  "Mirror Universe": ["mirror-universe", "20% 45%"],
  "Mishra's Factory": ["mishras-factory", "50% 45%"],
  "Mishra's Workshop": ["mishras-workshop", "38% 35%"],
  "Moat": ["moat", "50% 45%"],
  "Mox Emerald": ["mox-emerald", "50% 45%"],
  "Mox Jet": ["mox-jet", "50% 45%"],
  "Mox Pearl": ["mox-pearl", "50% 45%"],
  "Mox Ruby": ["mox-ruby", "50% 45%"],
  "Mox Sapphire": ["mox-sapphire", "50% 45%"],
  "Nether Void": ["nether-void", "50% 45%"],
  "Nevinyrral's Disk": ["nevinyrrals-disk", "50% 45%"],
  "Nicol Bolas": ["nicol-bolas", "28% 45%"],
  "Old Man of the Sea": ["old-man-of-the-sea", "29% 45%"],
  "Paralyze": ["paralyze", "50% 45%"],
  "Power Artifact": ["power-artifact", "0% 45%"],
  "Preacher": ["preacher", "50% 45%"],
  "Priest of Yawgmoth": ["priest-of-yawgmoth", "50% 45%"],
  "Prodigal Sorcerer": ["prodigal-sorcerer", "50% 45%"],
  "Psionic Blast": ["psionic-blast", "50% 45%"],
  "Recall": ["recall", "50% 45%"],
  "Red Elemental Blast": ["red-elemental-blast", "50% 45%"],
  "Regrowth": ["regrowth", "50% 45%"],
  "Relic Barrier": ["relic-barrier", "50% 45%"],
  "Royal Assassin": ["royal-assassin", "6% 45%"],
  "Sage of Lat-Nam": ["sage-of-lat-nam", "50% 45%"],
  "Savannah Lions": ["savannah-lions", "50% 45%"],
  "Sengir Vampire": ["sengir-vampire", "50% 45%"],
  "Serendib Efreet": ["serendib-efreet", "50% 45%"],
  "Serra Angel": ["serra-angel", "50% 45%"],
  "Shatter": ["shatter", "50% 45%"],
  "Shivan Dragon": ["shivan-dragon", "50% 45%"],
  "Sinkhole": ["sinkhole", "50% 45%"],
  "Sol Ring": ["sol-ring", "50% 45%"],
  "Sol'kanar the Swamp King": ["solkanar", "50% 45%"],
  "Spirit Link": ["spirit-link", "50% 45%"],
  "Stasis": ["stasis", "50% 45%"],
  "Stone Rain": ["stone-rain", "50% 45%"],
  "Strip Mine": ["strip-mine", "50% 45%"],
  "Su-Chi": ["su-chi", "50% 45%"],
  "Swords to Plowshares": ["swords-to-plowshares", "50% 45%"],
  "Sylvan Library": ["sylvan-library", "50% 45%"],
  "Terror": ["terror", "50% 45%"],
  "Tetravus": ["tetravus", "52% 50%"],
  "The Abyss": ["the-abyss", "50% 45%"],
  "The Rack": ["the-rack", "28% 45%"],
  "The Tabernacle at Pendrell Vale": ["the-tabernacle-at-pendrell-vale", "48% 50%"],
  "Time Vault": ["time-vault", "50% 45%"],
  "Time Walk": ["time-walk", "50% 45%"],
  "Timetwister": ["timetwister", "50% 45%"],
  "Tormod's Crypt": ["tormods-crypt", "50% 45%"],
  "Transmute Artifact": ["transmute-artifact", "58% 50%"],
  "Triskelion": ["triskelion", "50% 45%"],
  "Underworld Dreams": ["underworld-dreams", "50% 45%"],
  "Walking Dead": ["walking-dead", "50% 45%"],
  "Wheel of Fortune": ["wheel-of-fortune", "50% 45%"],
  "Whirling Dervish": ["whirling-dervish", "52% 50%"],
  "White Knight": ["white-knight", "50% 45%"],
  "Will-o'-the-Wisp": ["will-o-the-wisp", "50% 45%"],
  "Winter Orb": ["winter-orb", "50% 45%"],
  "Wrath of God": ["wrath-of-god", "50% 45%"],
  "Yawgmoth Demon": ["yawgmoth-demon", "50% 45%"]
};
const paintedColors = { W: ["savannah", "tundra"], U: ["tropical-island", "tundra"], B: ["bayou"], R: ["badlands"], G: ["bayou", "savannah", "tropical-island"], "": ["tundra", "badlands", "savannah"] };
const paintedPlaces = ["0% 10%", "18% 22%", "36% 8%", "54% 20%", "70% 12%", "86% 24%", "100% 14%", "100% 90%", "0% 88%"];

const paintedKind = type => ["Creature", "Land", "Artifact", "Enchantment", "Instant", "Sorcery"].find(kind => new RegExp(`\\b${kind}\\b`).test(type)) || "Enchantment";

/** The same card always gets the same place in the painting. */
function paintedNumber(name) {
  let number = 7;
  for (const letter of name) number = (number * 31 + letter.codePointAt(0)) >>> 0;
  return number;
}

/** Which painting each basic land in this game has. It keeps it for the whole game, also when the page is loaded again. */
let basicsSeen = { game: null, versions: {}, next: {} };

/** The lands of a player take turns, so that four in a row are as different as they can be. Only this page knows which one it is. */
function basicVersion(card, count) {
  const game = state.view?.gameId;
  if (!game || !card.id || count < 2) return 0;
  if (basicsSeen.game !== game) {
    let kept = null;
    try { kept = JSON.parse(sessionStorage.getItem("basics")); } catch { /* It starts anew. */ }
    basicsSeen = kept?.game === game && kept.versions && kept.next ? kept : { game, versions: {}, next: {} };
  }
  if (!(card.id in basicsSeen.versions)) {
    const line = `${card.ownerId || ""} ${card.name}`, turn = basicsSeen.next[line] ?? paintedNumber(game + line) % count;
    basicsSeen.versions[card.id] = turn;
    basicsSeen.next[line] = (turn + 1) % count;
    try { sessionStorage.setItem("basics", JSON.stringify(basicsSeen)); } catch { /* Then they are dealt again when the page is loaded again. */ }
  }
  return basicsSeen.versions[card.id] % count;
}

/** The colours of the frame. A land has the colours of the mana it makes. */
function paintedFrame(card, type) {
  const rules = card.rulesText || cardData(card).oracleText || "";
  const made = /\bLand\b/.test(type) ? [...new Set([...rules.matchAll(/Add ([^.\n]*)/g)].flatMap(match => match[1].match(/\{[WUBRG]\}/g) || []).map(symbol => symbol[1]))] : card.colors || cardData(card).colors || [];
  if (made.length > 2) return ["gold", "gold"];
  if (!made.length) return /\bLand\b/.test(type) ? ["land", "land"] : ["artifact", "artifact"];
  return [made[0], made.at(-1)];
}

/** What a card has become that is not printed on it: a creature, or another kind of land. Otherwise nothing. */
function changedForm(card) {
  const split = line => { const [types, kinds = ""] = line.split(" — "); return { types: types.split(" "), kinds: kinds.split(" ").filter(Boolean) }; };
  const printed = cardData(card).typeLine;
  if (!printed || !card.typeLine || card.typeLine === printed) return "";
  const was = split(printed), now = split(card.typeLine);
  if (now.types.includes("Creature") && !was.types.includes("Creature")) return "Creature";
  return (now.kinds.filter(kind => !was.kinds.includes(kind)).join(" ") || now.types.filter(type => !was.types.includes(type)).join(" "));
}

/** The layers of the waves, from the middle: how far out, how many degrees are drawn, and how many are left open. Each goes up in a whole circle. */
const waveLayers = [[14, 20, 20], [25, 20, 20], [36, 30, 30], [47, 40, 32]];

const drawing = (tag, attributes, ...inside) => {
  const made = document.createElementNS("http://www.w3.org/2000/svg", tag);
  for (const [name, value] of Object.entries(attributes)) made.setAttribute(name, value);
  made.append(...inside);
  return made;
};

/** Polished chrome: light and dark metal close together, as when it mirrors the sky and the ground. All waves share it. */
function chrome() {
  if ($("chrome")) return;
  const metal = [[0, "#ffffff"], [14, "#aab6c0"], [24, "#f7fbfd"], [38, "#5d6973"], [47, "#c3ced6"], [53, "#ffffff"], [64, "#6b7781"], [77, "#eef4f8"], [88, "#8996a1"], [100, "#ffffff"]];
  document.body.append(drawing("svg", { class: "chrome", width: 0, height: 0, "aria-hidden": "true" }, drawing("linearGradient", { id: "chrome", gradientUnits: "userSpaceOnUse", x1: -34, y1: -46, x2: 34, y2: 46 },
    ...metal.map(([place, color]) => drawing("stop", { offset: `${place}%`, "stop-color": color })))));
}

/** A creature that came this turn sends out waves from the middle of the card, for as long as it cannot attack. */
function showWaves(element, card) {
  const shown = element.querySelector(".waves"), sick = Boolean(card.summoningSick) && /\bCreature\b/.test(card.typeLine || "");
  element.classList.toggle("summoning-sick", sick);
  if (!sick) shown?.remove();
  if (!sick || shown) return;
  chrome();
  // An arc of this many degrees, turned so that one of them points straight up.
  const arc = (name, radius, drawn, open) => drawing("circle", { class: name, r: radius, pathLength: 360, "stroke-dasharray": `${drawn} ${open}`, "stroke-dashoffset": 90 + drawn / 2 });
  element.append(drawing("svg", { class: "waves", viewBox: "-52 -52 104 104", "aria-hidden": "true" }, drawing("circle", { class: "source", r: 4.5 }),
    ...waveLayers.map(([radius, drawn, open]) => {
      // The dark edge is as wide at the ends of an arc as along it.
      const edge = 2 * 57.3 / radius;
      return drawing("g", {}, arc("edge", radius, drawn + edge, open - edge), arc("metal", radius, drawn, open), arc("shine", radius + .9, drawn, open));
    })));
}

/** The cards are put on the table again at every change. The waves follow one clock, so they go on where they were and beat together. */
function keepWavesGoing() {
  for (const waves of document.querySelectorAll(".waves")) for (const animation of waves.getAnimations({ subtree: true })) animation.startTime = 0;
}

/** The cards with a painting that only you have. The server says which, and in a game, also those of the opponent. */
let yourCards = {};
/** Which part of such a painting to show on a narrow card, where it is not the middle. */
const ownPlaces = { demon: "4% 45%" };
fetch("/api/own-cards").then(answer => answer.ok ? answer.json() : {}).then(cards => { yourCards = cards; }).catch(() => { });

/** Which painting its owner alone has for this card, if any. */
function ownEdition(card) {
  const cards = card.ownerId ? state.view?.players.find(player => player.id === card.ownerId)?.ownCards : yourCards;
  return cards && Object.hasOwn(cards, card.name) ? cards[card.name] : null;
}

/** Cards whose painting changes when a certain card lies on them: the inventor on Basalt Monolith is in despair until he gets his Power Artifact. */
const happyWith = { "Basalt Monolith": "Power Artifact" };
function isHappy(card) {
  const wish = Object.hasOwn(happyWith, card.name) && happyWith[card.name];
  return Boolean(wish) && Boolean(state.view?.players.some(player => player.battlefield.some(other => other.attachedTo === card.id && other.name === wish)));
}

/** The painting of the card with the name before fades away over the new one. */
function fadeArt(element, before) {
  const art = element.querySelector(".card-art");
  if (!art || !element.isConnected || motionOff()) return;
  const [file, place] = paintedCards[before];
  const old = document.createElement("span");
  old.style.cssText = `position:absolute;inset:0;background:url("/img/cards/${file}.jpg") ${place} / cover`;
  art.append(old);
  old.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 900, easing: "ease-in-out", fill: "forwards" }).finished.catch(() => { }).finally(() => old.remove());
}

window.painted = {
  namePlayers,
  fitWriting,
  keepWavesGoing,
  /** Whether a card has whole paintings of its own, as the basic lands have. */
  hasPainting: name => Object.hasOwn(paintedBasics, name),

  /** Which of its pictures this card has in this game. */
  version: basicVersion,

  /** Called each time a card is drawn, since a card can change type, such as Mishra's Factory. */
  card(element, card) {
    const type = card.typeLine || cardData(card).typeLine || "", [first, last] = paintedFrame(card, type);
    element.dataset.kind = paintedKind(type).toLowerCase();
    element.style.setProperty("--frame-a", `var(--frame-${first})`);
    element.style.setProperty("--frame-b", `var(--frame-${last})`);
    const number = paintedNumber(card.name), choices = /\bLand\b/.test(type) && paintedColors[first] || paintedColors[(card.colors || [])[0] || ""];
    const basics = paintedBasics[card.name], [painting, place] = basics?.[basicVersion(card, basics.length)] || paintedLands[card.name] || [choices[number % choices.length], paintedPlaces[number % paintedPlaces.length]];
    element.style.setProperty("--art", `url("/img/battlefields/${painting}-small.jpg")`);
    element.style.setProperty("--art-place", place);
    if (basics) element.style.setProperty("--art-size", "cover"); else element.style.removeProperty("--art-size");
    const happy = isHappy(card), edition = ownEdition(card), own = happy ? paintedCards[happyWith[card.name]] : edition ? [edition, ownPlaces[edition] || "50% 45%"] : Object.hasOwn(paintedCards, card.name) && paintedCards[card.name];
    if (own) {
      element.style.setProperty("--art", `url("${edition && !happy ? "/api/own-cards/" + edition : `/img/cards/${own[0]}.jpg`}")`);
      element.style.setProperty("--art-place", own[1]);
      element.style.setProperty("--art-size", "cover");
    }
    if (Object.hasOwn(happyWith, card.name)) {
      if (element.dataset.happy !== undefined && element.dataset.happy !== String(happy)) fadeArt(element, happy ? card.name : happyWith[card.name]);
      element.dataset.happy = happy;
    } else delete element.dataset.happy;
    // A long name is written a little smaller, so that all of it can be read.
    element.style.setProperty("--name-size", Math.max(.72, Math.min(1, 14.5 / card.name.length)).toFixed(2));
    // The painting shows what the card is, so it needs no sign for its type.
    element.toggleAttribute("data-painted", Boolean(own));
    // A copy is still the card that was played, with a note on it that says what it is now, as on a real table.
    // So does a card that has changed its form, such as a land that is a creature now.
    const itself = document.documentElement.dataset.table && copiedBy(card), note = itself ? card.name : changedForm(card);
    const original = window.originalArt.card(element, itself || card.name, card);
    // A printed card lies still.
    window.livingCards.card(element, original ? "" : card.name);
    if (itself) write(element.querySelector(".card-name"), itself);
    if (note) element.dataset.note = note; else delete element.dataset.note;
    showWaves(element, card);
  },

  /** Called when the whole game has been drawn. */
  table(view) {
    layFan(view);
    for (const mana of document.querySelectorAll(".mana")) mana.classList.toggle("none", / 0$/.test(mana.textContent));
    const yours = view.activePlayer === view.you, playing = view.phase === "PLAYING", opponent = $("opponent-name").textContent;
    $("turn-whose").textContent = view.phase === "FINISHED" ? "The game is over" : !playing ? "Opening hands" : yours ? "Your turn" : `${opponent}'s turn`;
    fitWhose();
    if (playing) $("game").dataset.turn = yours ? "own" : "opponent"; else delete $("game").dataset.turn;
    $("turn-number").textContent = [playing && `Turn ${view.turn}, ${window.seats.stepName(view).toLowerCase()}`, window.match.label(view)].filter(Boolean).join(". ");
    $("turn-waiting").textContent = !view.waitingFor ? "" : view.waitingFor === view.you ? "Waiting for you" : `Waiting for ${opponent}`;
    window.seats.table(view);
    window.battlefield.lay(view);
    if (document.documentElement.dataset.table) paintStack(view);
    // Creatures that fight stand in front of the others.
    const fighting = new Set((view.attacks || []).flatMap(attack => [attack.attackerId, ...attack.blockers]));
    const engaged = new Set((view.attacks || []).filter(attack => attack.blocked).flatMap(attack => [attack.attackerId, ...attack.blockers]));
    for (const [id, element] of state.cards) {
      element.classList.toggle("fighting", fighting.has(element.dataset.on || id));
      element.classList.toggle("engaged", engaged.has(element.dataset.on || id));
    }
    showAttacked(view);
    $("game").dataset.choice = view.decision?.kind || "";
    const heading = $("decision-panel").querySelector("h3");
    // Kinds without a title of their own are shown as the server names them.
    if (heading && heading.textContent === view.decision?.kind.replaceAll("_", " ")) heading.textContent = { PRIORITY: "What will you do?", KEEP_OR_MULLIGAN: "Keep this hand?" }[view.decision.kind] || heading.textContent;
  }
};

/** What was written on the left the last time it was made to fit. */
let fitted = "";

/** The writing on the left is as large as there is room for. A long name takes the place of the older news first, and is written smaller only when that is not enough. */
function fitWriting() {
  const rail = document.querySelector(".middle-rail"), full = () => rail.scrollHeight > rail.clientHeight + 1;
  // The same words in the same window fit as they did.
  const words = [innerWidth, innerHeight, document.documentElement.dataset.table, $("game").dataset.log, rail.innerText].join("|");
  if (words === fitted) return;
  fitted = words;
  rail.classList.remove("one-line");
  rail.style.removeProperty("--fit");
  if (!document.documentElement.dataset.table || $("game").dataset.log !== undefined) return;
  if (full()) rail.classList.add("one-line");
  for (let fit = .95; fit >= .6 && full(); fit -= .05) rail.style.setProperty("--fit", fit.toFixed(2));
}
addEventListener("resize", fitWriting);

/** Whose turn it is: a long name gets smaller letters, so that it is not broken in the middle. Only a very long one still is. */
let whoseFitted = "";
function fitWhose() {
  const line = $("turn-whose"), key = `${line.textContent}|${line.clientWidth}|${innerHeight}|${document.documentElement.dataset.table || ""}`;
  if (key === whoseFitted || !line.clientWidth) return;
  line.style.fontSize = ""; line.style.overflowWrap = "normal";
  const size = parseFloat(getComputedStyle(line).fontSize), over = line.scrollWidth / line.clientWidth;
  if (over > 1) line.style.fontSize = `${Math.max(12, Math.floor(size / over * 9.7) / 10)}px`;
  line.style.overflowWrap = "";
  whoseFitted = `${line.textContent}|${line.clientWidth}|${innerHeight}|${document.documentElement.dataset.table || ""}`;
}
addEventListener("resize", () => { if ($("turn-whose")) fitWhose(); });

/** A hand is held like a fan: each card is turned a little more than the one before it, and the outer ones lie lower. */
function layFan(view) {
  const hand = view.hand || [], middle = (hand.length - 1) / 2, fan = $("opponent-fan");
  const lay = (element, index, middle) => {
    const beside = index - middle;
    element.style.setProperty("--turn", `${(beside * Math.min(3, 10 / Math.max(1, middle))).toFixed(2)}deg`);
    element.style.setProperty("--drop", (beside * beside * Math.min(.02, .16 / Math.max(1, middle * middle))).toFixed(4));
  };
  $("hand").style.setProperty("--room", Math.max(1, hand.length));
  hand.forEach((card, index) => { const element = state.cards.get(card.id); if (element) lay(element, index, middle); });
  // The opponent's cards are only counted. The server never says which they are.
  const count = view.players[1].handSize;
  while (fan.children.length > count) fan.lastChild.remove();
  while (fan.children.length < count) fan.append(Object.assign(document.createElement("i"), { className: "card-back" }));
  fan.style.setProperty("--room", Math.max(1, count));
  fan.setAttribute("aria-label", `${shownName(view.players[1])} has ${count} ${count === 1 ? "card" : "cards"} in hand`);
  fan.title = fan.getAttribute("aria-label");
  [...fan.children].forEach((back, index) => lay(window.sleeves.put(back, view.players[1]), index, (count - 1) / 2));
}

/** Where a card goes to or comes from when it is not on the table. */
function placeOfZone(owner, zone) {
  if (zone === "HAND" && owner === "opponent" && $("opponent-fan").offsetWidth) return $("opponent-fan");
  const pile = window.seats.place(owner, zone);
  if (pile) return pile;
  const name = { GRAVEYARD: "graveyard", HAND: "hand-count", LIBRARY: "library-count" }[zone];
  return name ? $(`${owner}-${name}`) : null;
}

/** The middle of a library. Before the game begins it is not on the table, and then it is thought to lie in the corner of its owner. */
function libraryAt(owner) {
  const element = placeOfZone(owner, "LIBRARY"), zoom = zoomOfPage();
  return element?.getBoundingClientRect().width ? middleOf(element) : { x: innerWidth / zoom * .9, y: innerHeight / zoom * (owner === "own" ? .8 : -.1), shown: true };
}

/** A spell on the stack is shown as the card itself, with who cast it and what it aims at. */
function paintStack(view) {
  const inPlay = new Set(view.players.flatMap(player => player.battlefield.map(card => card.id)));
  for (const item of view.stack || []) {
    const row = document.querySelector(`#stack-list [data-stack-id="${item.id}"]`);
    if (!row) continue;
    const text = document.createElement("span"), title = document.createElement("strong"), whose = item.controllerId === view.you ? "You" : $("opponent-name").textContent;
    const isSpell = item.card && !inPlay.has(item.card.id);
    title.textContent = item.card?.name || "An ability";
    text.append(title, `${isSpell ? "Cast" : "Used"} by ${whose === "You" ? "you" : whose}${item.x ? `, X is ${item.x}` : ""}`);
    if (item.targets.length) text.append(document.createElement("br"), `Target: ${item.targets.map(describe).join(", ")}`);
    row.replaceChildren(text);
    if (!isSpell) continue;
    const element = state.cards.get(item.card.id) || makeCard(item.card, "stack");
    element.classList.remove("tapped", "raised", "fighting", "engaged", "attached");
    delete element.dataset.on;
    showCost(element, item.card);
    element.ondblclick = null;
    // While a target is chosen, the click goes on to the row.
    element.onclick = () => { if (!state.pendingAction) { state.pile = null; inspectCard(item.card, "stack"); } };
    window.painted.card(element, item.card);
    row.prepend(element);
  }
}

/*
 * Motion. Each movement answers one question: where did the card go, who hit whom, who lost life. The server often sends
 * many updates at once, so they are shown one at a time. The player chooses the speed or turns it all off, and it is
 * off when the computer asks for less motion.
 */
const motion = { before: new Map(), stacked: new Map(), planned: [], struckUntil: 0, pile: new Map() };

const motionOff = () => document.documentElement.dataset.motion === "off" || matchMedia("(prefers-reduced-motion: reduce)").matches;
/** How long something takes, in milliseconds, at the speed the player has chosen. */
const pace = duration => document.documentElement.dataset.motion === "quick" ? duration : duration * 1.6;
const zoomOfPage = () => $("effects").currentCSSZoom || 1;

/** The middle of an element, in the measure of the page. A turned card has the same middle as an upright one. */
function middleOf(element) {
  const box = element.getBoundingClientRect(), zoom = zoomOfPage();
  return { x: (box.left + box.width / 2) / zoom, y: (box.top + box.height / 2) / zoom, height: box.height / zoom };
}

/** Where a player, a card or something on the stack is, or was before this update. */
function placeOf(id, view) {
  const player = view.players.findIndex(item => item.id === id);
  if (player >= 0) return middleOf($(player ? "opponent-life" : "own-life"));
  const element = state.cards.get(id);
  if (element?.isConnected) return middleOf(element);
  return motion.before.get(id) || motion.stacked.get(id) || null;
}

function addEffect(className, place, text = "") {
  const element = document.createElement("div");
  element.className = className;
  element.textContent = text;
  element.style.left = `${place.x}px`;
  element.style.top = `${place.y}px`;
  $("effects").append(element);
  return element;
}

/** Plays once and is then taken away. */
function playOnce(element, frames, options) {
  element.animate(frames, { fill: "both", ...options }).finished.then(() => element.remove(), () => element.remove());
}

function showNumber(place, text, kind, delay) {
  playOnce(addEffect(`number ${kind}`, place, text), [{ opacity: 0, transform: "translate(-50%, -50%) scale(.5)" }, { opacity: 1, transform: "translate(-50%, -60%) scale(1.15)", offset: .15 },
    { opacity: 1, transform: "translate(-50%, -80%) scale(1)", offset: .7 }, { opacity: 0, transform: "translate(-50%, -130%) scale(1)" }], { duration: pace(1000), delay });
}

/** A copy of a card that has left the table, so that it can still be seen dying. */
function ghostOf(old) {
  const ghost = old.element.cloneNode(true);
  ghost.removeAttribute("id");
  delete ghost.dataset.stackId;
  ghost.className = `game-card ghost${old.onStack ? " from-stack" : ""}`;
  ghost.style.width = `${old.width}px`;
  ghost.style.left = `${old.x}px`;
  ghost.style.top = `${old.y}px`;
  $("effects").append(ghost);
  return ghost;
}

function drawLines(view) {
  const svg = $("target-lines"), lines = [];
  for (const attack of view.attacks || []) for (const blocker of attack.blockers) lines.push([blocker, attack.attackerId, "block"]);
  for (const [blocker, attacker] of motion.planned) lines.push([blocker, attacker, "block"]);
  for (const item of view.stack || []) for (const target of item.targets) lines.push([item.id, target, item.controllerId === view.you ? "mine" : "theirs"]);
  svg.replaceChildren();
  drawPileLines(lines.filter(([from, to]) => motion.pile.has(from) && motion.pile.has(to)));
  for (const [from, to, kind] of lines) {
    if (motion.pile.has(from) && motion.pile.has(to)) continue;
    const piled = motion.pile.get(from), start = piled?.place || placeOf(from, view), end = motion.pile.get(to)?.place || placeOf(to, view);
    if (!start || !end) continue;
    const path = document.createElementNS("http://www.w3.org/2000/svg", "path"), bend = Math.min(70, Math.hypot(end.x - start.x, end.y - start.y) / 5);
    const over = { x: (start.x + end.x) / 2, y: (start.y + end.y) / 2 - (piled ? bend : 0) }, tip = kind === "block" ? end : atEdge(to, over, end);
    path.setAttribute("d", `M${start.x} ${start.y}Q${over.x} ${over.y} ${tip.x} ${tip.y}`);
    path.setAttribute("class", kind);
    path.setAttribute("marker-end", `url(#tip-${kind})`);
    svg.append(path);
  }
}

/** Just inside the edge of a card on the table, so that the arrow does not cover the card it points at. */
function atEdge(id, from, middle) {
  const element = state.cards.get(id);
  if (!element?.isConnected) return middle;
  const box = element.getBoundingClientRect(), zoom = zoomOfPage(), x = from.x - middle.x, y = from.y - middle.y;
  // A card turned 45 degrees is a diamond, whose sides are halfway in from the corners of its box.
  const out = Math.min(box.width / 2 / zoom / Math.abs(x || 1), box.height / 2 / zoom / Math.abs(y || 1)) * (element.matches(".half-turn.tapped") ? .6 : .88);
  return out < 1 ? { x: middle.x + x * out, y: middle.y + y * out } : middle;
}

/** From one spell on the stack to another, such as a Counterspell: over the top of the pile, down to the edge of the target that can be seen. */
function drawPileLines(lines) {
  const svg = $("pile-lines"), former = new Set([...svg.children].map(path => path.dataset.line));
  svg.replaceChildren();
  for (const [from, to] of lines) {
    const source = motion.pile.get(from), target = motion.pile.get(to), wide = target.element.offsetWidth, left = target.place.x - wide / 2;
    const [next] = [...motion.pile.values()].filter(other => other.place.x > target.place.x).sort((a, b) => a.place.x - b.place.x);
    const middle = left + Math.min(wide, next ? next.place.x - target.place.x : wide) / 2, end = target.place.y - target.element.offsetHeight / 2 - 5;
    const path = document.createElementNS("http://www.w3.org/2000/svg", "path"), glide = source.glide;
    path.setAttribute("marker-end", "url(#tip-pile)");
    path.dataset.line = `${from} ${to}`;
    svg.append(path);
    // A new spell is held up before it is laid down, and an opponent can answer in that time. So the line follows the card.
    const follow = () => {
      if (!path.isConnected) return;
      const box = source.element.getBoundingClientRect(), zoom = zoomOfPage(), start = { x: (box.left + box.width * .75) / zoom, y: box.top / zoom - 2 };
      const x = Math.max(left + 8, Math.min(middle, box.left / zoom - 8)), top = Math.min(start.y, end) - 58;
      path.setAttribute("d", `M${start.x} ${start.y}C${start.x} ${top} ${x} ${top} ${x} ${end}`);
      if (glide?.playState === "running") requestAnimationFrame(follow);
    };
    follow();
    if (former.has(path.dataset.line) || motionOff()) continue;
    const risen = glide ? Math.max(0, glide.effect.getTiming().delay + pace(200) - (glide.currentTime || 0)) : 0;
    path.animate([{ opacity: 0 }, { opacity: 1 }], { duration: pace(150), delay: risen, fill: "backwards" });
  }
}

/** Creatures attack a player, and never a creature. The portrait of that player says how many are not blocked, also while blocks are being chosen. */
function showAttacked(view) {
  const before = ["DECLARE_ATTACKERS", "DECLARE_BLOCKERS"].includes(view.step), defender = view.activePlayer === view.you ? "opponent" : "own";
  const meets = attack => attack.blocked || motion.planned.some(([, id]) => id === attack.attackerId || attack.band?.includes(id));
  const free = before ? (view.attacks || []).filter(attack => !meets(attack)).length : 0;
  for (const side of ["own", "opponent"]) {
    const seat = $(`${side}-seat`), count = side === defender ? free : 0;
    let note = seat.querySelector(".attacked");
    if (!count) { note?.remove(); continue; }
    if (!note) seat.append(note = Object.assign(document.createElement("span"), { className: "attacked" }));
    note.textContent = `${count} attack${count === 1 ? "s" : ""}${side === "own" ? " you" : ""}`;
  }
}

/** Shows blocks that are chosen but not confirmed. */
window.painted.blocks = pairs => {
  motion.planned = pairs;
  showAttacked(state.view);
  if (document.documentElement.dataset.table) drawLines(state.view);
};

/** Mana is usually tapped by the server or by clicking the land, so its many buttons are folded together. */
window.painted.actions = root => {
  const buttons = [...root.querySelectorAll(".decision-button")].filter(button => button.textContent.startsWith("Tap ") && !button.classList.contains("tap-all"));
  if (!document.documentElement.dataset.table || buttons.length < 2) return;
  const fold = document.createElement("details"), title = document.createElement("summary");
  title.textContent = `Tap for mana yourself (${buttons.length})`;
  fold.append(title, ...buttons);
  root.append(fold);
};

/**
 * Cards held up as a fan to leaf through. The cards near the pointer lie further apart, so that a whole library fits, and
 * the one that is pointed at is large. They glide after the pointer, equally fast on every screen. All that changes while
 * they move is where each card is, which is also what costs a phone the least.
 * "seen" is told which card is the large one, and "press" which one is clicked.
 */
window.painted.fan = (cards, { focus = 0, label = "", seen = () => {}, press = () => {} }) => {
  const strip = document.createElement("div"), last = cards.length - 1, glide = 55;
  strip.className = "strip";
  strip.tabIndex = 0;
  strip.setAttribute("role", "slider");
  strip.setAttribute("aria-label", label);
  strip.setAttribute("aria-valuemin", 1);
  strip.setAttribute("aria-valuemax", cards.length);
  const held = cards.map(card => {
    const holder = document.createElement("div"), element = drawnCard(card);
    showCost(element, card);
    holder.className = "held";
    holder.append(element);
    strip.append(holder);
    const place = holder.animate([{ transform: "none" }, { transform: "none" }], { duration: 1000, fill: "both" });
    place.pause();
    return { holder, element, place };
  });
  let wanted = focus, now = focus, large = -1, edge = 0, room = 0, wide = 0, frame = 0, before = 0;

  function lay() {
    const at = last ? room * now / last : 0, top = Math.round(now);
    held.forEach((one, index) => {
      const away = index - now, close = Math.max(0, 1 - Math.abs(away)), near = close * close * (3 - 2 * close);
      const x = away <= 0 ? at * (1 - (now ? (-away / now) ** .62 : 0)) : at + (room - at) * (away / (last - now)) ** .62, side = room ? x / room - .5 : 0;
      const transform = `translate3d(${Math.round((edge + x) * 4) / 4}px, ${Math.round(side * side * wide * 2.48) / 4}px, 0) rotate(${(side * 22 * (1 - near)).toFixed(1)}deg) scale(${(.77 + .23 * near).toFixed(3)})`;
      // A card that hardly moves is left alone.
      if (one.transform !== transform) one.place.effect.setKeyframes([{ transform: one.transform = transform }, { transform }]);
      // Only the few cards that change places with each other are given a new place in the pile.
      const depth = index === top ? 2 * cards.length : index < top ? index : last - index;
      if (one.depth !== depth) one.holder.style.zIndex = one.depth = depth;
    });
  }
  function step(time) {
    const passed = Math.min(64, Math.max(0, time - before)), left = wanted - now;
    before = time;
    now = motionOff() || Math.abs(left) < .004 ? wanted : wanted - left * Math.exp(-passed / glide);
    lay();
    frame = now === wanted || !strip.isConnected ? 0 : requestAnimationFrame(step);
  }
  function look(next) {
    wanted = Math.min(last, Math.max(0, next));
    const nearest = Math.round(wanted);
    if (nearest !== large) {
      large = nearest;
      strip.setAttribute("aria-valuenow", nearest + 1);
      strip.setAttribute("aria-valuetext", cards[nearest].name);
      seen(nearest);
    }
    if (!frame && now !== wanted) { before = performance.now(); frame = requestAnimationFrame(step); }
  }
  function measure() {
    wide = held[0].holder.offsetWidth;
    // A few cards lie beside each other in the middle, and many fill the whole width.
    const width = Math.min(strip.clientWidth, wide * (1 + last * .95));
    edge = (strip.clientWidth - width) / 2;
    room = width - wide;
    lay();
  }
  const follow = event => {
    if (!room) return;
    const at = ((event.clientX - strip.getBoundingClientRect().left) / zoomOfPage() - edge - wide / 2) / room * last, whole = Math.round(at), beside = at - whole;
    // The fan rests a little on every card, so that one is always easy to read.
    look(whole + beside * Math.abs(2 * beside));
  };
  const settle = () => look(Math.round(wanted));
  // The clicks that opened the fan must not choose a card that nobody has seen yet.
  let openFrom = performance.now() + 700;
  strip.addEventListener("pointermove", follow);
  strip.addEventListener("pointerdown", event => { follow(event); strip.setPointerCapture?.(event.pointerId); });
  for (const name of ["pointerup", "pointercancel", "pointerleave"]) strip.addEventListener(name, settle);
  strip.addEventListener("click", () => { if (performance.now() >= openFrom) press(Math.round(wanted)); });
  strip.addEventListener("keydown", event => {
    const step = { ArrowLeft: -1, ArrowRight: 1, PageUp: -5, PageDown: 5, Home: -cards.length, End: cards.length }[event.key];
    if (step) look(Math.round(wanted) + step); else if (event.key === "Enter" || event.key === " ") press(Math.round(wanted)); else return;
    event.preventDefault();
  });
  new ResizeObserver(() => requestAnimationFrame(() => { if (strip.isConnected) measure(); })).observe(strip);
  return {
    strip, look, elements: held.map(({ element }) => element),
    /** Called when the fan is on the page. */
    start() { measure(); look(focus); },
    focus: () => Math.round(wanted),
    /** The fan has just come back under the pointer. */
    rest() { openFrom = performance.now() + 700; },
    /** The first card whose name begins with this, or has it somewhere. */
    find(text) {
      const written = plainName(text), names = cards.map(card => plainName(card.name)), found = names.findIndex(name => name.startsWith(written));
      const index = found >= 0 ? found : names.findIndex(name => name.includes(written));
      if (written && index >= 0) look(index);
    },
  };
};

/** Where the player was in the fan of cards. */
let leafing = {};

/**
 * Cards that are not on the table, such as a library that is searched, are held up as a fan. The first click picks a card, and the second takes it.
 * Only the player who chooses gets these cards from the server. A library lies as it is, with its top card to the left, and is shuffled afterwards.
 * The fan can be laid aside to look at the battlefield and the graveyards, and is as it was when it comes back.
 */
window.painted.spread = (root, decision, choose) => {
  const known = new Map((decision.cards || []).map(card => [card.id, card])), cards = decision.options.map(id => known.get(id));
  if (!document.documentElement.dataset.table || cards.length < 2 || cards.includes(undefined)) return false;
  const area = document.createElement("section"), caption = document.createElement("p"), find = document.createElement("input");
  area.id = "spread";
  area.setAttribute("aria-label", choiceTitles[decision.kind] || "Choose a card");
  find.placeholder = "Find a card";
  find.setAttribute("aria-label", "Find a card");
  caption.setAttribute("aria-live", "polite");
  // The table can be drawn again while the player thinks, such as after a lost connection.
  const question = `${state.gameId} ${state.revision}`, former = leafing.question === question ? leafing : {};
  let picked = former.picked ?? null;
  const take = addActionButton(root, "", () => { if (picked !== null) { area.remove(); choose([cards[picked].id]); } });
  if (decision.minimum === 0) addActionButton(root, refusals[decision.kind] || "None", () => { area.remove(); choose([]); }, "secondary");
  const remember = () => { leafing = { question, focus: fan.focus(), picked, aside: area.classList.contains("aside") }; };
  const pick = index => {
    if (picked === index) { take.click(); return; }
    picked = index;
    showPicked();
    remember();
  };
  const showPicked = () => {
    fan.elements.forEach((element, index) => element.classList.toggle("selected", index === picked));
    take.disabled = picked === null;
    setText(take, picked === null ? "Pick a card first" : `Take ${cards[picked].name}`);
  };
  const fan = window.painted.fan(cards, {
    focus: former.focus ?? Math.floor((cards.length - 1) / 2), label: "Leaf through the cards with the arrow keys, and press Enter to pick one", press: pick,
    seen: index => { setText(caption, `${cards[index].name} (${index + 1} of ${cards.length})`); remember(); },
  });
  find.addEventListener("input", () => fan.find(find.value));
  find.addEventListener("keydown", event => { if (event.key === "Enter") pick(fan.focus()); });
  const top = document.createElement("div");
  top.className = "spread-top";
  top.append(Object.assign(document.createElement("h3"), { textContent: choiceTitles[decision.kind] || "Choose a card" }));
  const aside = addActionButton(top, "See battlefield", () => {
    area.classList.toggle("aside");
    nameAside();
    fan.rest();
    remember();
  }, "secondary");
  const nameAside = () => { aside.textContent = area.classList.contains("aside") ? "Back to the cards" : "See battlefield"; };
  area.classList.toggle("aside", Boolean(former.aside));
  nameAside();
  top.append(find);
  area.append(top, fan.strip, caption);
  $("game").append(area);
  fan.start();
  showPicked();
  if (!motionOff() && !former.question) area.animate([{ opacity: 0 }, { opacity: 1 }], { duration: pace(160) });
  return true;
};

/** A card that is only looked at. It is not one of the cards on the table. */
function drawnCard(card) {
  const known = state.cards.get(card.id), element = (known || makeCard(card, "looked at")).cloneNode(true);
  if (!known) state.cards.delete(card.id);
  window.painted.card(element, card);
  element.removeAttribute("id");
  element.removeAttribute("tabindex");
  delete element.dataset.cardId;
  element.className = "game-card";
  return element;
}

/** Updates that have arrived but are not shown yet. */
const waiting = { updates: [], timer: null, until: 0, showing: false };
/** Nobody watches a hidden page, and browsers let it wait for a very long time. */
const atOnce = () => motionOff() || document.hidden;

/** How long a player needs to see what happened, before the next thing. What the opponent does needs longer than what you did yourself. */
const timeToSee = { SPELL_CAST: [1300, 1000], ABILITY_ACTIVATED: [700, 300], ABILITY_TRIGGERED: [600, 600], SPELL_RESOLVED: [500, 500], ABILITY_RESOLVED: [400, 400], SPELL_DID_NOT_RESOLVE: [700, 700], SPELL_COUNTERED: [1100, 1100],
  LAND_PLAYED: [600, 250], ATTACKER_DECLARED: [800, 300], BLOCKER_DECLARED: [800, 400], DAMAGE_DEALT: [750, 750], MANA_BURNED: [1000, 1000], LIFE_CHANGED: [500, 500], CARD_DRAWN: [350, 350], CARD_DISCARDED: [500, 300], LIBRARY_SHUFFLED: [900, 900], HAND_AND_GRAVEYARD_SHUFFLED: [900, 900], TAPPED: [200, 100] };

/** Several cards drawn at once come one by one, after a hand that is thrown away. What triggers from them waits until the last one is there. */
function dealing(events) {
  const turns = new Map(), drawn = {};
  for (const event of events) if (event.type === "CARD_MOVED" && event.from === "LIBRARY" && event.to === "HAND") {
    drawn[event.playerId] = (drawn[event.playerId] || 0) + 1;
    turns.set(event, drawn[event.playerId] - 1);
  }
  const most = Math.max(0, ...Object.values(drawn)), start = events.some(event => event.type === "CARD_MOVED" && event.from === "HAND") ? 200 : 0;
  return most < 2 ? { wait: () => 0, time: 0 } : { wait: event => turns.has(event) ? start + turns.get(event) * 110 : 0, time: start + (most - 1) * 110 + 340 };
}

/** In a mulligan, the whole hand goes into the library before the new one comes, one card after the other. In milliseconds. */
const redeal = { apart: 45, away: 300, pause: 220, start: count => count ? (count - 1) * redeal.apart + redeal.away + redeal.pause : 0, time: 45 * 6 + 300 + 220 + 6 * 110 + 340 };
/** The players who are dealt a whole new hand before the game begins. */
const redealtIn = (events, view) => new Set(view.phase === "OPENING_HANDS" ? events.filter(event => event.type === "LIBRARY_SHUFFLED").map(event => event.playerId) : []);

/** The player's own turn is over although they did not end it, and they still hold something they could have wanted to play. */
const endedByItself = (view, before) => Boolean(before) && before.gameId === view.gameId && before.activePlayer === before.you && view.activePlayer !== view.you && view.phase !== "FINISHED"
  && ["PLAY_LAND", "CAST", "USE_ABILITY"].includes(state.sentPayload?.action) && (before.hand || []).some(card => !/\bLand\b/.test(card.typeLine || ""));

function timeFor(update, before = state.view) {
  const { view, events = [] } = update.payload;
  const turn = before && view.activePlayer !== before.activePlayer ? firstRound(view) ? 800 : endedByItself(view, before) ? 1400 : 450 : 0;
  return pace(dealing(events).time + Math.max(turn, redealtIn(events, view).size ? redeal.time : 0, window.blackjack.timeFor(view, before), ...events.map(event => (timeToSee[event.type] || [0, 0])[event.playerId === view.you ? 1 : 0])));
}

/** Keeps an update until the one before it has been seen. Returns false when it should be shown at once. */
window.painted.hold = message => {
  if (waiting.showing) return false;
  if (!document.documentElement.dataset.table || atOnce() || !state.view || message.payload?.view?.gameId !== state.gameId || state.view.subgame !== message.payload.view.subgame && !waiting.updates.length) {
    window.painted.forget();
    return false;
  }
  // Whoever gives up is done with this game, and does not wait for the dice or for anything else that moves.
  if (message.payload.view.phase === "FINISHED" && state.conceded === state.gameId) {
    message.payload.events = [...waiting.updates.flatMap(update => update.payload.events || []), ...message.payload.events || []];
    window.painted.forget();
    return false;
  }
  message.receivedAt = performance.now();
  // Whoever has acted has seen what was there, so the answer to it never waits for an earlier movement to end.
  if (message.commandId && message.commandId !== waiting.answered && !waiting.updates.length) waiting.until = 0;
  waiting.answered = message.commandId ?? waiting.answered;
  waiting.updates.push(message);
  if (!waiting.timer) showNextUpdate();
  return true;
};

function showNextUpdate() {
  clearTimeout(waiting.timer);
  waiting.timer = null;
  if (!state.view || waiting.updates[0]?.payload.view.gameId !== state.gameId) window.painted.forget();
  const rest = waiting.until - performance.now();
  if (waiting.updates.length && rest > 5 && !atOnce()) waiting.timer = setTimeout(showNextUpdate, rest);
  else if (waiting.updates.length) {
    let next = waiting.updates.shift();
    // A step where nothing happens is not worth a stop: the table goes straight on to the next thing that does.
    while (waiting.updates.length && (atOnce() || !timeFor(next))) {
      const later = waiting.updates.shift();
      later.payload.events = [...(next.payload.events || []), ...(later.payload.events || [])];
      next = later;
    }
    // When much is waiting it goes faster, so that nobody waits long for their own turn. What happens to a spell always gets most of its time.
    const all = [next, ...waiting.updates], left = waiting.updates.reduce((sum, update, index) => sum + timeFor(update, all[index].payload.view), 0), hurry = Math.max(1, left / 12000);
    // The card is flipped over the table as it was. What it hits is still there, and leaves when this is over.
    const flight = window.blackjack.flip(next.payload.view, state.view);
    if (flight) {
      waiting.updates.unshift(next);
      waiting.until = performance.now() + flight;
      waiting.timer = setTimeout(showNextUpdate, flight);
      showBusy();
      return;
    }
    waiting.until = performance.now() + timeFor(next) / (window.blackjack.timeFor(next.payload.view, state.view) || next.payload.events?.some(event => event.type.startsWith("SPELL_")) ? Math.min(hurry, 1.25) : hurry);
    showBusy();
    waiting.showing = true;
    // The next update is always planned, also after an error. Otherwise the game would stand still until the server sends something.
    try { handleMessage(next); } finally {
      waiting.showing = false;
      if (waiting.updates.length && !waiting.timer) waiting.timer = setTimeout(showNextUpdate, waiting.until - performance.now());
      showBusy();
    }
  }
  showBusy();
}

function showBusy() {
  $("game").classList.toggle("catching-up", waiting.updates.length > 0);
  window.feel?.showMain();
}

/** Goes on to the next thing at once, for a player who has seen enough of this one. */
window.painted.skip = () => {
  if (!waiting.updates.length) return;
  waiting.until = 0;
  showNextUpdate();
};

/** The clock is always the newest one, also while older updates are shown. */
window.painted.clock = clock => {
  const newest = waiting.updates.at(-1);
  if (!newest) return;
  newest.payload.view.clock = clock;
  newest.receivedAt = performance.now();
};

/** While older updates are shown, the choices on the screen are no longer the ones the server asks for. */
window.painted.busy = () => waiting.updates.length > 0;

window.painted.forget = () => {
  clearTimeout(waiting.timer);
  Object.assign(waiting, { updates: [], timer: null, until: 0 });
  showBusy();
};

/** What the table shows now takes this long, and what comes from the server is shown after it. */
window.painted.wait = time => { waiting.until = Math.max(waiting.until, performance.now() + time); };

/** What has happened in a game but has not been shown, when a whole new table comes instead of the updates that wait. */
window.painted.unseen = (gameId, revision) => waiting.updates.map(update => update.payload).filter(({ view }) => view.gameId === gameId && view.revision <= revision).flatMap(({ events = [] }) => events);

/** Called before the table is drawn again: remembers where everything was. */
window.painted.before = () => {
  motion.planned = [];
  motion.before.clear();
  motion.stacked.clear();
  if (!document.documentElement.dataset.table || $("game").hidden) return;
  for (const [id, element] of state.cards) {
    if (!element.isConnected) continue;
    const row = element.closest("[data-stack-id]");
    motion.before.set(id, { ...middleOf(element), width: element.offsetWidth, turn: getComputedStyle(element).transform, onStack: Boolean(row), element });
  }
  const held = window.feel?.heldPlace();
  if (held) motion.before.set(held.id, held.place);
  for (const [id, { element, card, spell }] of motion.pile) {
    const now = middleOf(element);
    motion.stacked.set(id, now);
    if (spell) motion.before.set(card, { ...now, width: element.getBoundingClientRect().width / zoomOfPage(), turn: "none", onStack: true, element });
  }
  // A card that has been flipped goes on from where it landed.
  const landed = window.blackjack.landed();
  if (landed) motion.before.set(landed.id, landed.place);
};

/** Called after the table is drawn. Returns false when the plain table should use its own movement. */
window.painted.play = (events, view, previous) => {
  if (!document.documentElement.dataset.table) { $("target-lines").replaceChildren(); $("pile-lines").replaceChildren(); return false; }
  for (const element of state.cards.values()) for (const animation of element.getAnimations()) if (animation.id !== "striking") animation.cancel();
  const still = motionOff() || !previous || previous.gameId !== view.gameId || previous.subgame !== view.subgame;
  // The rest of the pile stays where it is until a countered spell and the one that countered it are gone.
  const dealt = dealing(events);
  layPile(view, !still, events.some(event => event.type === "SPELL_COUNTERED") ? pace(800) : 0, pace(dealt.time));
  drawLines(view);
  if (still) return true;
  window.livingCards.happened(events, view, previous);

  // A card that is drawn again after a mulligan has been in the library too, so it leaves with the others.
  const redealt = redealtIn(events, view), handed = new Map(redealt.has(view.you) ? view.hand.map((card, index) => [card.id, index]) : []), returned = handed.size ? (previous.hand || []).filter(card => motion.before.has(card.id)) : [];
  const pile = handed.size ? libraryAt("own") : null, over = redeal.start(returned.length) + (handed.size - 1) * 110 + 340;
  // The table is not laid before the game begins, so the library is shown for as long as it is needed.
  if (pile?.shown) for (let i = 0; i < 4; i++) playOnce(window.sleeves.put(addEffect("card-back", { x: pile.x - i, y: pile.y - i * 2 }), view.players[0]), [{ transform: "translate(-50%, -50%)", opacity: 0 }, { transform: "translate(-50%, -50%)", opacity: 1, offset: .08 },
    { transform: "translate(-50%, -50%)", opacity: 1, offset: .9 }, { transform: "translate(-50%, -50%)", opacity: 0 }], { duration: pace(over) });
  returned.forEach((card, index) => {
    const old = motion.before.get(card.id), end = pile, ghost = ghostOf(old), from = `translate(-50%, -50%) ${old.turn === "none" ? "" : old.turn}`;
    ghost.classList.add("handed");
    playOnce(ghost, [{ transform: from, opacity: 1 }, { transform: `translate(calc(-50% + ${end.x - old.x}px), calc(-50% + ${end.y - old.y}px)) scale(.3)`, opacity: 1, offset: .92 }, { transform: `translate(calc(-50% + ${end.x - old.x}px), calc(-50% + ${end.y - old.y}px)) scale(.3)`, opacity: 0 }],
      { duration: pace(redeal.away), delay: pace(index * redeal.apart), easing: "ease-in" });
    motion.before.delete(card.id);
  });

  // Combat first: each creature strikes what it damages. Everything that follows from it waits for the hit.
  const fighters = new Set(events.filter(event => event.type === "COMBAT_DAMAGE_DEALT").map(event => event.cardId));
  const isPlayer = id => view.players.some(player => player.id === id);
  // A creature that tramples strikes its blocker first, and what is left goes on to the player.
  const strikes = events.filter(event => event.type === "DAMAGE_DEALT" && fighters.has(event.cardId) && event.targetId && event.amount).sort((one, two) => isPlayer(one.targetId) - isPlayer(two.targetId));
  const blockerOf = event => isPlayer(event.targetId) ? strikes.findLast(other => other.cardId === event.cardId && !isPlayer(other.targetId)) : undefined;
  const trampled = new Set(strikes.filter(blockerOf).map(event => event.targetId)), surge = pace(380);
  const hit = strikes.length ? pace(210) : 0, gone = strikes.length ? pace(420) + (trampled.size ? surge / 2 : 0) : 0;
  if (strikes.length) motion.struckUntil = performance.now() + gone;
  // A countered spell is struck and leaves first, and then the one that countered it.
  const countered = new Set(events.filter(event => event.type === "SPELL_COUNTERED" && motion.before.get(event.cardId)?.onStack).map(event => event.cardId));
  const counter = events.find(event => ["SPELL_RESOLVED", "ABILITY_RESOLVED"].includes(event.type) && !countered.has(event.cardId))?.cardId;
  const ghosts = new Map();
  for (const event of events) {
    const old = event.type === "CARD_MOVED" && motion.before.get(event.cardId);
    if (!old || state.cards.get(event.cardId)?.isConnected || ghosts.has(event.cardId)) continue;
    const ghost = ghostOf(old), owner = event.playerId === view.you ? "own" : "opponent";
    const pile = placeOfZone(owner, event.to), end = window.livingCards.mouthFor(event.cardId) || (pile ? middleOf(pile) : old);
    ghosts.set(event.cardId, ghost);
    // It leaves faster than something new arrives, and only what died in combat waits.
    const from = `translate(-50%, -50%) ${old.turn === "none" ? "" : old.turn}`, resolves = old.onStack && events.some(other => other.type === "SPELL_RESOLVED" && other.cardId === event.cardId);
    // A spell that does what it says flares up before it goes.
    if (resolves && !countered.size) {
      playOnce(ghost, [{ transform: from, opacity: 1, filter: "brightness(1)" }, { transform: `${from} scale(1.16)`, opacity: 1, filter: "brightness(1.5)", offset: .32, easing: "ease-in" },
        { transform: `translate(calc(-50% + ${end.x - old.x}px), calc(-50% + ${end.y - old.y}px)) scale(.25)`, opacity: .3, filter: "brightness(1)" }], { duration: pace(430), easing: "ease-out" });
      continue;
    }
    playOnce(ghost, [{ transform: from, opacity: 1 }, { transform: `translate(calc(-50% + ${end.x - old.x}px), calc(-50% + ${end.y - old.y}px)) scale(.25)`, opacity: .3 }],
      { duration: pace(260), delay: !old.onStack ? gone : countered.has(event.cardId) ? pace(500) : countered.size ? pace(780) : 0, easing: "ease-in" });
  }

  for (const [id, element] of state.cards) {
    // The list of the stack only says what lies there. The cards themselves move over the table.
    if (!element.isConnected || element.closest("[data-stack-id]")) continue;
    const old = motion.before.get(id), now = middleOf(element), turn = getComputedStyle(element).transform;
    if (old) {
      const dx = old.x - now.x, dy = old.y - now.y, size = old.width / (element.offsetWidth || 1);
      if (old.turn !== turn) element.animate([{ transform: old.turn }, { transform: turn }], { duration: pace(170), easing: "ease-out" });
      if (Math.hypot(dx, dy) > 2) element.animate([{ translate: `${dx}px ${dy}px`, scale: String(size) }, { translate: "0px 0px", scale: "1" }],
        { duration: pace(280), delay: element.classList.contains("fighting") ? 0 : gone, fill: "backwards", easing: "cubic-bezier(.2,.8,.2,1)", composite: "add" });
      continue;
    }
    // Something new on the table comes from where it was: a library, the opponent's hand, or nowhere for a token.
    const move = events.find(event => event.type === "CARD_MOVED" && event.cardId === id), owner = move?.playerId === view.you ? "own" : "opponent";
    const place = handed.get(id), from = place === undefined && placeOfZone(owner, move?.from), start = place !== undefined ? pile : from ? middleOf(from) : now;
    const options = { duration: pace(340), delay: place === undefined ? gone + pace(dealt.wait(move)) : pace(redeal.start(returned.length) + place * 110), fill: "backwards", easing: "cubic-bezier(.2,.8,.2,1)" };
    element.animate([{ translate: `${start.x - now.x}px ${start.y - now.y}px`, scale: ".3" }, { translate: "0px 0px", scale: "1" }], { ...options, composite: "add" });
    element.animate([{ opacity: 0 }, { opacity: 1, offset: .4 }, { opacity: 1 }], options);
  }
  // The opponent draws a card, or takes one back.
  const taken = events.filter(event => event.type === "CARD_MOVED" && event.to === "HAND" && event.playerId !== view.you), backs = [...$("opponent-fan").children].slice(-taken.length || Infinity);
  backs.forEach((back, index) => {
    const from = taken[index] && placeOfZone("opponent", taken[index].from), now = middleOf(back);
    if (!from) return;
    const options = { duration: pace(340), delay: pace(dealt.wait(taken[index])), fill: "backwards", easing: "cubic-bezier(.2,.8,.2,1)" };
    back.animate([{ translate: `${middleOf(from).x - now.x}px ${middleOf(from).y - now.y}px`, scale: ".4" }, { translate: "0px 0px", scale: "1" }], { ...options, composite: "add" });
    back.animate([{ opacity: 0 }, { opacity: 1, offset: .4 }, { opacity: 1 }], options);
  });

  // The opponent's mulligan is the same, seen from behind: the backs go to the library and come out again.
  if (redealt.size && !redealt.has(view.you) || redealt.size > 1) [...$("opponent-fan").children].forEach((back, index) => {
    const now = middleOf(back), end = libraryAt("opponent"), away = { translate: `${end.x - now.x}px ${end.y - now.y}px`, scale: ".4" }, whole = redeal.start(7) + 340, still = { translate: "0px 0px", scale: "1" };
    back.animate([still, { ...away, offset: redeal.away / whole }, { ...away, offset: 1 - 340 / whole }, still], { duration: pace(whole), delay: pace(index * redeal.apart), easing: "ease-in-out", composite: "add" });
  });

  if (trampled.size) window.sounds?.trample(hit / 1000, surge * .9 / 1000);
  const struck = new Set();
  for (const event of strikes) {
    const start = motion.before.get(event.cardId), end = motion.before.get(event.targetId) || placeOf(event.targetId, view);
    if (!start || !end) continue;
    const far = Math.hypot(end.x - start.x, end.y - start.y) || 1, reach = Math.min(far * .55, 150) / far, dx = (end.x - start.x) * reach, dy = (end.y - start.y) * reach;
    if (!struck.has(event.cardId)) {
      // A copy strikes, because the table is often drawn again before the blow is over. The card itself is hidden meanwhile.
      const dying = ghosts.get(event.cardId), fighter = dying || ghostOf(start), turn = start.turn === "none" ? "" : start.turn;
      const blow = [{ translate: "0px 0px", easing: "ease-in" }, { translate: `${-dx * .12}px ${-dy * .12}px`, offset: .2, easing: "ease-in" }, { translate: `${dx}px ${dy}px`, offset: .5, easing: "ease-out" }, { translate: "0px 0px" }];
      if (dying) dying.animate(blow, { duration: hit * 2 });
      else {
        fighter.style.transform = `translate(-50%, -50%) ${turn}`;
        playOnce(fighter, blow, { duration: hit * 2 });
        state.cards.get(event.cardId)?.animate([{ opacity: 0 }, { opacity: 0 }], { duration: hit * 2, id: "striking" });
      }
    }
    struck.add(event.cardId);
    if (!isPlayer(event.targetId)) showNumber(end, `−${event.amount}`, "loss", hit);
    const blocker = blockerOf(event), through = blocker && (motion.before.get(blocker.targetId) || placeOf(blocker.targetId, view));
    if (through) showTrample(through, end, event.amount, hit, surge);
  }
  for (const event of events) {
    if (event.type === "DAMAGE_DEALT" && event.amount && event.targetId && !fighters.has(event.cardId)) {
      const start = event.cardId && (motion.before.get(event.cardId) || placeOf(event.cardId, view)), end = motion.before.get(event.targetId) || placeOf(event.targetId, view);
      if (!end) continue;
      if (start) throwBolt(start, end);
      if (!view.players.some(player => player.id === event.targetId)) showNumber(end, `−${event.amount}`, "loss", pace(220));
    }
    if (event.type === "LIFE_CHANGED") {
      const life = $(event.playerId === view.you ? "own-life" : "opponent-life"), place = middleOf(life), delay = trampled.has(event.playerId) ? hit + surge * .85 : hit || (events.some(other => other.type === "DAMAGE_DEALT") ? pace(220) : 0);
      showNumber({ x: place.x, y: place.y + (event.playerId === view.you ? -34 : 52) }, event.amount > 0 ? `+${event.amount}` : `−${-event.amount}${events.some(other => other.type === "MANA_BURNED" && other.playerId === event.playerId) ? " mana burn" : ""}`, event.amount > 0 ? "gain" : "loss", delay);
      life.animate([{ transform: "scale(1)" }, { transform: "scale(1.5)", offset: .3 }, { transform: "scale(1)" }], { duration: pace(420), delay });
    }
    if (countered.has(event.cardId) && event.type === "SPELL_COUNTERED") {
      const start = motion.before.get(counter), end = motion.before.get(event.cardId);
      if (start) throwBolt(start, end);
      showNumber(end, "Countered", "loss", pace(200));
    }
    if (["LIBRARY_SHUFFLED", "HAND_AND_GRAVEYARD_SHUFFLED"].includes(event.type) && previous.phase === "PLAYING") showShuffle(event.playerId === view.you ? "own" : "opponent");
    if (event.type === "SPELL_DID_NOT_RESOLVE" && motion.before.get(event.cardId)) showNumber(motion.before.get(event.cardId), "No effect", "loss", 0);
  }
  if (view.phase === "PLAYING" && (previous.phase !== "PLAYING" || previous.activePlayer !== view.activePlayer)) announceTurn(view, previous);
  return true;
};

/** Two halves of a library fall into each other, twice, and the library goes back to its place. Both players see it. */
function showShuffle(owner) {
  const board = $(`${owner}-board`).getBoundingClientRect(), zoom = zoomOfPage(), place = { x: (board.left + board.width / 2) / zoom, y: (board.top + board.height / 2) / zoom }, end = middleOf(placeOfZone(owner, "LIBRARY"));
  for (let i = 0; i < 12; i++) {
    const back = window.sleeves.put(addEffect("card-back", place), state.view?.players[owner === "own" ? 0 : 1]), left = i % 2 ? 1 : -1, lift = -i * 1.5;
    const apart = `translate(calc(-50% + ${left * 46}px), calc(-50% + ${lift}px)) rotate(${left * 7}deg)`, together = `translate(-50%, calc(-50% + ${lift}px))`, late = i * .008;
    playOnce(back, [{ transform: together, opacity: 0 }, { transform: together, opacity: 1, offset: .06 }, { transform: apart, offset: .22 }, { transform: together, offset: .34 + late }, { transform: apart, offset: .52 },
      { transform: together, offset: .64 + late }, { transform: together, opacity: 1, offset: .8, easing: "ease-in" }, { transform: `translate(calc(-50% + ${end.x - place.x}px), calc(-50% + ${end.y - place.y}px)) scale(.2)`, opacity: .3 }], { duration: pace(900), easing: "ease-in-out" });
  }
}

/** What a blocker could not stop: splinters fly from it, and a glowing arc with the rest of the damage goes on into the life of the player. */
function showTrample(start, end, amount, delay, duration) {
  const across = end.x - start.x, down = end.y - start.y, far = Math.hypot(across, down) || 1, side = across < 0 ? -1 : 1, bend = Math.min(110, far * .4) * side;
  const middle = { x: (start.x + end.x) / 2 + down / far * bend, y: (start.y + end.y) / 2 - across / far * bend };
  const along = (from, by, to, part) => (1 - part) ** 2 * from + 2 * part * (1 - part) * by + part * part * to;
  for (let i = 0; i < 9; i++) {
    const way = Math.atan2(down, across) + (i - 4) * .33, out = 90 + i * 37 % 70;
    playOnce(addEffect("splinter", start), [{ transform: `translate(-50%, -50%) rotate(${way}rad)`, opacity: 0 }, { opacity: 1, offset: .02 }, { opacity: 1, offset: .55 }, { transform: `translate(calc(-50% + ${Math.cos(way) * out}px), calc(-50% + ${Math.sin(way) * out}px)) rotate(${way + 2}rad) scale(.5)`, opacity: 0 }], { duration: duration * .9, delay, easing: "ease-out" });
  }
  const trail = addEffect("trample", { x: 0, y: 0 }), drawing = document.createElementNS("http://www.w3.org/2000/svg", "svg"), path = document.createElementNS("http://www.w3.org/2000/svg", "path");
  path.setAttribute("d", `M${start.x} ${start.y}Q${middle.x} ${middle.y} ${end.x} ${end.y}`);
  path.setAttribute("pathLength", "1");
  drawing.append(path);
  trail.append(drawing);
  path.animate([{ strokeDashoffset: 1 }, { strokeDashoffset: 0, offset: .6 }, { strokeDashoffset: 0 }], { duration: duration * 1.6, delay, fill: "backwards", easing: "linear" });
  playOnce(trail, [{ opacity: 0 }, { opacity: 1, offset: .02 }, { opacity: 1, offset: .62 }, { opacity: 0 }], { duration: duration * 1.6, delay });
  const steps = Array.from({ length: 13 }, (_, step) => ({ transform: `translate(calc(-50% + ${along(start.x, middle.x, end.x, step / 12) - start.x}px), calc(-50% + ${along(start.y, middle.y, end.y, step / 12) - start.y}px)) scale(${.75 + step / 30})`, opacity: step ? 1 : 0 }));
  playOnce(addEffect("number surge", start, String(amount)), steps, { duration: duration * .96, delay, easing: "linear" });
}

function throwBolt(start, end) {
  const bolt = addEffect("bolt", start), angle = Math.atan2(end.y - start.y, end.x - start.x);
  playOnce(bolt, [{ transform: `translate(-100%, -50%) rotate(${angle}rad)`, opacity: 1 }, { transform: `translate(calc(-100% + ${end.x - start.x}px), calc(-50% + ${end.y - start.y}px)) rotate(${angle}rad)`, opacity: 1 }], { duration: pace(220), easing: "ease-in" });
}

/**
 * Where along the middle line the stack hides the least. It lies in the middle when nothing is there, and otherwise as near it as it can. It
 * keeps its place until the stack is empty, so that nothing jumps.
 */
function placeOfPile(line, zoom, height) {
  const middle = line.left + line.width / 2, y = line.top + line.height / 2;
  if (!window.matchMedia("(min-width: 1001px) and (min-height: 560px)").matches) return middle;
  const wide = height * zoom * 5 / 7 * 1.1, tall = height * zoom * 1.35, half = Math.max(0, line.width / 2 - wide);
  const taken = [...document.querySelectorAll(".card-row .game-card, .piles > :not([hidden]), .seat")].map(element => element.getBoundingClientRect()).filter(box => box.width && box.bottom > y - tall / 2 && box.top < y + tall / 2);
  const hides = x => taken.reduce((sum, box) => sum + Math.max(0, Math.min(box.right, x + wide / 2) - Math.max(box.left, x - wide / 2)) * Math.max(0, Math.min(box.bottom, y + tall / 2) - Math.max(box.top, y - tall / 2)), 0);
  let best = { x: middle, cost: hides(middle) };
  for (let away = wide / 4; away <= half; away += wide / 4) for (const x of [middle + away, middle - away]) {
    const cost = hides(x) + away * wide * .08;
    if (cost < best.cost) best = { x, cost };
  }
  return best.x;
}

/**
 * The stack lies as a pile over the middle of the table until the server says that something has left it, with the newest on top.
 * What is new is first held up, so that both players see it before anything comes of it. It waits until the cards that are drawn have come.
 * A card in the pile can be chosen as a target.
 */
function layPile(view, move, delay = 0, cards = 0) {
  const stack = view.stack || [], known = new Set(stack.map(item => item.id));
  for (const [id, old] of motion.pile) {
    if (known.has(id)) continue;
    motion.pile.delete(id);
    // A spell goes on as a card. An ability, or a copy of a spell, is just over. The card that was flipped has already left the pile.
    if (move && !old.spell && !old.element.dataset.flipped) playOnce(old.element, [{ opacity: 1, scale: "1", filter: "brightness(1)" }, { opacity: 1, scale: "1.12", filter: "brightness(1.5)", offset: .4 }, { opacity: 0, scale: ".8", filter: "brightness(1)" }], { duration: pace(320), easing: "ease-in" });
    else old.element.remove();
  }
  const line = $("table-middle").getBoundingClientRect(), zoom = zoomOfPage(), step = Math.min(56, line.width / zoom * .6 / Math.max(1, stack.length - 1));
  if (!stack.length) motion.pileAt = null;
  else motion.pileAt ??= (placeOfPile(line, zoom, Math.min(140, innerHeight / zoom * .2) * 1.4) - line.left) / (line.width || 1);
  stack.forEach((item, index) => {
    const beside = index - (stack.length - 1) / 2, place = { x: (line.left + line.width * motion.pileAt) / zoom + beside * step, y: (line.top + line.height / 2) / zoom + beside * 14 };
    let piled = motion.pile.get(item.id), frames = null, options = null;
    if (piled) {
      const old = middleOf(piled.element);
      piled.unseen?.cancel();
      if (piled.place.x === place.x && piled.place.y === place.y) return;
      frames = [{ translate: `${old.x - place.x}px ${old.y - place.y}px` }, { translate: "0px 0px" }];
      options = { duration: pace(240), delay, fill: "backwards", easing: "ease-out" };
    } else {
      const mine = item.controllerId === view.you, spell = item.kind === "SPELL", element = pileCard(item, mine);
      piled = { element, spell, card: item.card?.id };
      motion.pile.set(item.id, piled);
      $("effects").append(element);
      if (!motionOff()) element.animate([{ transform: "translate(-50%, -50%)" }, { transform: "translate(-50%, calc(-50% - 6px))" }], { duration: 1100, iterations: Infinity, direction: "alternate", easing: "ease-in-out" });
      const old = motion.before.get(item.card?.id), start = old || middleOf(placeOfZone(mine ? "own" : "opponent", "HAND")), size = old ? Math.min(1.2, old.width / (element.offsetWidth || 1)) : .45;
      // It is held up in the middle, or beside the pile when it aims at something there.
      const time = timeToSee[item.kind.startsWith("SPELL") ? "SPELL_CAST" : "ABILITY_ACTIVATED"][mine ? 1 : 0], up = "1.28", rise = Math.min(240, time * .5) / time, fall = 1 - Math.min(200, time * .4) / time, center = `${item.targets.some(id => known.has(id)) ? element.offsetWidth * .65 : -beside * step}px ${-beside * 14}px`;
      frames = [{ translate: `${start.x - place.x}px ${start.y - place.y}px`, scale: String(size), easing: "cubic-bezier(.2,.8,.2,1)" }, { translate: center, scale: up, offset: rise },
        { translate: center, scale: up, offset: fall, easing: "ease-in-out" }, { translate: "0px 0px", scale: "1" }];
      options = { duration: pace(time), delay: cards, fill: "backwards" };
      if (move && cards) piled.unseen = element.animate([{ opacity: 0 }, { opacity: 0 }], { duration: cards });
    }
    piled.place = place;
    piled.element.style.left = `${place.x}px`;
    piled.element.style.top = `${place.y}px`;
    piled.element.style.zIndex = 10 + index;
    piled.glide?.cancel();
    piled.glide = move ? piled.element.animate(frames, options) : null;
  });
  captionPile(view, move, delay + cards);
  placeNames();
}

/** The topmost spell in words, and a ring around what it aims at. The arrow shows the same, but not everybody sees where it ends. */
function captionPile(view, move, wait) {
  const stack = view.stack || [], top = stack.at(-1), former = $("pile-caption");
  document.querySelectorAll(".aimed-at").forEach(element => element.classList.remove("aimed-at", "by-them"));
  if (!top) { former?.remove(); return; }
  const mine = top.controllerId === view.you, name = top.card?.name || "an ability", who = mine ? "You" : $("opponent-name").textContent;
  const does = top.kind === "SPELL" ? mine ? "cast" : "casts" : top.kind === "SPELL_COPY" ? mine ? "copy" : "copies" : mine ? "use" : "uses";
  for (const id of top.targets) for (const element of [state.cards.get(id), motion.pile.get(id)?.element]) {
    element?.classList.add("aimed-at");
    element?.classList.toggle("by-them", !mine);
  }
  const caption = former || addEffect("", { x: 0, y: 0 }), more = document.createElement("small"), aims = top.targets.map(describe);
  caption.id = "pile-caption";
  caption.textContent = `${who} ${does} ${name}${top.x ? `, X is ${top.x}` : ""}`;
  more.textContent = [aims.length ? `Aims at ${aims.join(", ")}` : "", stack.length > 1 ? `Resolves first of ${stack.length}` : ""].filter(Boolean).join(". ");
  if (more.textContent) caption.append(more);
  const { place, element } = motion.pile.get(top.id), under = place.y + element.offsetHeight / 2 + 12;
  caption.style.left = `${place.x}px`;
  caption.style.top = `${under}px`;
  if (move && caption.dataset.top !== top.id) caption.animate([{ opacity: 0 }, { opacity: 1 }], { duration: pace(200), delay: pace(120) + wait, fill: "backwards" });
  caption.dataset.top = top.id;
}

/**
 * The names of the players who can be chosen, in the middle of the table, so that nobody has to aim at the corner.
 * They are always in the middle of the table, right below the opponent's cards. The pile fades while they are there.
 */
function namePlayers(ids, choose) {
  $("named-players")?.remove();
  const named = document.documentElement.dataset.table && state.view ? state.view.players.filter(player => ids.includes(player.id)) : [];
  if (!named.length) return;
  const names = document.createElement("div");
  names.id = "named-players";
  names.toggleAttribute("data-only", ids.length === named.length);
  for (const player of [...named].reverse()) {
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = player.id === state.view.you ? "You" : player.name;
    button.dataset.playerId = player.id;
    button.className = player.id === state.view.you ? "you" : "";
    if (choose) button.addEventListener("click", () => choose(player.id));
    names.append(button);
  }
  document.querySelector(".app-shell").append(names);
  placeNames();
}

function placeNames() {
  const names = $("named-players");
  if (!names) return;
  const line = $("table-middle").getBoundingClientRect(), zoom = zoomOfPage();
  names.style.left = `${(line.left + line.width / 2) / zoom}px`;
  names.style.top = `${(line.top + line.height / 2) / zoom}px`;
}

function pileCard(item, mine) {
  const shown = item.card && state.cards.get(item.card.id), element = shown ? shown.cloneNode(true) : document.createElement("div");
  if (!shown) element.append(Object.assign(document.createElement("div"), { className: "card-name", textContent: item.card?.name || "An ability" }));
  element.removeAttribute("id");
  element.removeAttribute("tabindex");
  delete element.dataset.cardId;
  element.dataset.stackId = item.id;
  element.className = `game-card piled ${mine ? "mine" : "theirs"}${window.sounds?.isLegendary(item.card) && item.kind === "SPELL" ? " legendary" : ""}`;
  if (item.kind !== "SPELL") element.append(Object.assign(document.createElement("div"), { className: "pile-label", textContent: item.kind === "SPELL_COPY" ? "Copy" : "Ability" }));
  element.addEventListener("click", () => {
    const target = targetOnStack(item);
    if (target) submitTarget(target);
    else if (!state.pendingAction && item.card) inspectCard(item.card, "stack");
  });
  return element;
}

/** A turn that ends by itself can look like a mistake of the game, so the table says why, long enough to be read. */
function sayWhyItEnded(previous, delay) {
  const zoom = zoomOfPage(), line = $("table-middle").getBoundingClientRect(), why = whyNothingMore(previous);
  const note = addEffect("turn-why", { x: (line.left + line.width / 2) / zoom, y: (line.top + line.height / 2) / zoom }, "Nothing more to play now");
  for (const reason of why) note.append(Object.assign(document.createElement("span"), { textContent: reason }));
  playOnce(note, [{ opacity: 0, transform: "translate(-50%, -40%)" }, { opacity: 1, transform: "translate(-50%, -50%)", offset: .1 }, { opacity: 1, transform: "translate(-50%, -50%)", offset: .88 }, { opacity: 0, transform: "translate(-50%, -50%)" }],
    { duration: pace(why.length ? 1900 : 1300), delay, easing: "ease-out" });
}

/** Each player's first turn has a banner over the table, and so has every turn of your own. When the opponent begins, a mark at the left edge, on their side, is enough. */
const firstRound = view => view.turn <= 2 || view.activePlayer === view.you;

function announceTurn(view, previous) {
  document.querySelectorAll("#effects :is(.turn-banner, .turn-mark, .turn-why)").forEach(element => element.remove());
  const zoom = zoomOfPage(), yours = view.activePlayer === view.you, whose = yours ? "own" : "opponent", text = $("turn-whose").textContent, delay = Math.max(0, motion.struckUntil - performance.now());
  if (firstRound(view)) {
    const line = $("table-middle").getBoundingClientRect(), banner = addEffect(`turn-banner ${whose}`, { x: (line.left + line.width / 2) / zoom, y: (line.top + line.height / 2) / zoom }, text);
    playOnce(banner, [{ opacity: 0, transform: "translate(-50%, -50%) scaleX(.6)" }, { opacity: 1, transform: "translate(-50%, -50%) scaleX(1)", offset: .2 }, { opacity: 1, transform: "translate(-50%, -50%)", offset: .75 }, { opacity: 0, transform: "translate(-50%, -50%)" }],
      { duration: pace(1100), delay, easing: "ease-out" });
    return;
  }
  if (endedByItself(view, previous)) sayWhyItEnded(previous, delay);
  const bar = $(`${whose}-seat`).getBoundingClientRect(), mark = addEffect(`turn-mark ${whose}`, { x: 0, y: (yours ? bar.top - 30 * zoom : bar.bottom + 30 * zoom) / zoom }, text);
  playOnce(mark, [{ transform: "translate(-100%, -50%)", easing: "cubic-bezier(.2,.8,.2,1)" }, { transform: "translate(0, -50%)", offset: .2 }, { transform: "translate(0, -50%)", offset: .82, easing: "ease-in" }, { transform: "translate(-100%, -50%)" }],
    { duration: pace(1300), delay });
}

(() => {
  const line = document.createElement("div");
  line.className = "turn-line";
  line.innerHTML = '<strong id="turn-whose"></strong><span id="turn-number"></span><span id="turn-waiting"></span><span id="short-clock"></span>';
  document.querySelector(".middle-rail").prepend(line);

  const fan = document.createElement("div");
  fan.id = "opponent-fan";
  fan.setAttribute("role", "img");
  // A tap on a phone brings the cards out, and a tap elsewhere puts them back.
  fan.tabIndex = 0;
  document.querySelector(".opponent-zone .player-bar").append(fan);

  const effects = document.createElement("div");
  effects.id = "effects";
  effects.setAttribute("aria-hidden", "true");
  effects.innerHTML = `<svg><defs>${["block", "mine", "theirs", "pile"].map(kind => `<marker id="tip-${kind}" class="${kind}" viewBox="0 0 10 10" refX="7" refY="5" markerWidth="4" markerHeight="4" orient="auto"><path d="M0 0 10 5 0 10z"/></marker>`).join("")}</defs><g id="target-lines"></g></svg><svg id="pile-lines"></svg>`;
  document.querySelector(".app-shell").append(effects);
  document.addEventListener("visibilitychange", showNextUpdate);
  addEventListener("resize", () => { if (state.view && document.documentElement.dataset.table && !$("game").hidden) { layPile(state.view, false); drawLines(state.view); } });

  const moving = document.createElement("select");
  moving.id = "motion-picker";
  moving.setAttribute("aria-label", "Speed of the game");
  moving.append(new Option("Calm", "calm"), new Option("Quick", "quick"), new Option("No animations", "off"));
  let speed = null;
  try { speed = localStorage.getItem("motion"); } catch { }
  moving.value = ["quick", "off"].includes(speed) ? speed : "calm";
  document.documentElement.dataset.motion = moving.value;
  moving.addEventListener("change", () => {
    document.documentElement.dataset.motion = moving.value;
    showNextUpdate();
    try { localStorage.setItem("motion", moving.value); } catch { }
  });
  document.querySelector(".top-actions").prepend(moving);

  const picker = document.createElement("select");
  picker.id = "table-picker";
  picker.setAttribute("aria-label", "Table");
  picker.append(new Option("Plain table", "plain"), ...Object.entries(paintedTables).map(([value, name]) => new Option(name, value)));
  const show = table => {
    if (paintedTables[table] || Object.values(homeTables).some(([name]) => name === table)) document.documentElement.dataset.table = table; else delete document.documentElement.dataset.table;
  };
  // Any picture the player has. Choosing it without one asks for it.
  const OWN = window.playmat.TABLE;
  picker.append(new Option("Your playmat", OWN));
  if (window.playmat.exists()) paintedTables[OWN] = "Your playmat";
  let chosen = null;
  // A browser that refuses to store anything can still change the table until the page is closed.
  try { chosen = localStorage.getItem("table"); } catch { }
  picker.value = chosen === "plain" || paintedTables[chosen] ? chosen : "bayou";
  show(picker.value);
  picker.addEventListener("change", () => {
    if (picker.value === OWN && !paintedTables[OWN]) {
      picker.value = document.documentElement.dataset.table || "plain";
      window.playmat.open();
      return;
    }
    show(picker.value);
    if (state.view && !$("game").hidden) renderGame(state.view);
    if (guest.option?.selected) return;
    guest.own = picker.value;
    try { localStorage.setItem("table", picker.value); } catch { }
  });

  window.playmat.initialize(table => {
    if (table) paintedTables[OWN] = "Your playmat"; else delete paintedTables[OWN];
    if (!table && picker.value !== OWN) return;
    picker.value = table || "bayou";
    picker.dispatchEvent(new Event("change"));
  });

  // The table of the opponent. Whoever has chosen the plain one keeps it, and it can be changed as any other.
  const guest = { game: null, option: null, own: null };
  const goHome = () => {
    if (!guest.option) return;
    const own = guest.option.selected ? guest.own : picker.value;
    guest.option.remove();
    guest.game = guest.option = null;
    picker.value = own;
    show(own);
  };
  window.painted.visit = view => {
    if (guest.game === view.gameId) return;
    goHome();
    const [table, name] = homeTables[view.players[1].avatar] || [];
    if (!table || picker.value === "plain") return;
    Object.assign(guest, { game: view.gameId, option: new Option(name, table), own: picker.value });
    picker.append(guest.option);
    picker.value = table;
    show(table);
  };
  new MutationObserver(() => { if ($("game").hidden) goHome(); }).observe($("game"), { attributeFilter: ["hidden"] });
  const choice = document.createElement("label"), word = document.createElement("span");
  choice.className = "table-choice";
  word.textContent = "Table";
  choice.append(word, picker);
  document.querySelector(".top-actions").prepend(choice);

  // A few players own a playmat of the owner of the server, and can play on it here too. The others are not told.
  fetch("/api/playmats").then(answer => answer.ok ? answer.json() : []).then(tables => {
    if (!tables.includes("playmat")) return;
    paintedTables.playmat = "The OST playmat";
    picker.append(new Option(paintedTables.playmat, "playmat"));
    if (chosen === "playmat" && guest.option?.selected && guest.own === "bayou") guest.own = chosen;
    if (chosen !== "playmat" || picker.value !== "bayou") return;
    picker.value = chosen;
    show(chosen);
    if (state.view && !$("game").hidden) renderGame(state.view);
  }).catch(() => { });
})();
