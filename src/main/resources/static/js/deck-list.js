// Reads a deck list with one card per line, such as "4 Lightning Bolt". JSON card counts work too.

const deckHeading = /^(deck|main ?deck|main ?board|lands?|creatures?|spells?|artifacts?|enchantments?|instants?|sorcer(y|ies)|other( spells)?)\s*(\(\d+\))?\s*:?$/i;

/** Many lists write "Juzam Djinn" for Juzám Djinn, so accents and upper and lower case make no difference. */
function plainName(name) { return name.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase(); }

/** Returns the main deck as card counts by exact card name. The sideboard is left out, because games have no sideboarding. */
function parseDeckList(text, knownNames) { return readDeck(text, knownNames, true).main; }

/**
 * Reads the main deck, the sideboard and the name, if the list has one. The sideboard comes after a line with "Sideboard",
 * or each of its lines begins with "SB:". Unknown cards in the sideboard can be ignored, since they are not needed to play.
 */
function readDeck(text, knownNames, ignoreUnknownInSideboard = false) {
  if (text.trim().startsWith("{")) return { name: null, main: parseJsonDeck(text), sideboard: {} };
  const names = new Map([...knownNames].map(name => [plainName(name), name]));
  const main = {}, sideboard = {};
  let deck = main, deckName = null;
  const unknown = new Set();
  for (const rawLine of text.split("\n")) {
    const line = rawLine.trim();
    if (/^sideboard\b/i.test(line)) { deck = sideboard; continue; }
    // MTG Arena starts its lists with "About" and "Name <deck name>".
    if (/^name\s/i.test(line)) { deckName = line.slice(5).trim(); continue; }
    if (!line || /^(\/\/|#|about$)/i.test(line) || deckHeading.test(line)) continue;
    const target = /^sb:/i.test(line) ? sideboard : deck;
    const [, count, rest] = line.replace(/^sb:\s*/i, "").match(/^(?:(\d+)\s*x?\s+)?(.+)$/i);
    // Some sites add the printing, such as "4 Lightning Bolt (LEA) 161", and Moxfield may add *F* for foil.
    const written = rest.replace(/(\s+\*[a-z]+\*)+$/i, "").replace(/\s+\([a-z0-9]{2,6}\)(\s+\S+)?$/i, "").replace(/[\u2018\u2019]/g, "'").trim();
    const name = names.get(plainName(written));
    if (name) target[name] = (target[name] || 0) + Number(count || 1);
    else if (target === main || !ignoreUnknownInSideboard) unknown.add(written);
  }
  if (unknown.size) throw new Error(`These cards are not in the game yet: ${[...unknown].join(", ")}.`);
  return { name: deckName, main, sideboard };
}

function parseJsonDeck(text) {
  try { return JSON.parse(text); }
  catch { throw new Error("The deck starts with { but is not valid JSON. Write one card per line instead, such as \"4 Lightning Bolt\"."); }
}
