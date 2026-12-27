#!/usr/bin/env python3
"""Counts what the rules engine would need for the cards of Premodern. See docs/PREMODERN.md.

It reads Scryfall's bulk file "default_cards" from this computer and never the network:

  python scripts/premodern_inventory.py --bulk data/scryfall/raw/default-cards.jsonl.gz [--write]

With --write it also writes src/test/resources/premodern/cards.json, which PremodernInventoryTest checks. That file holds names, sets and what
each card was sorted as, but no rules text.

How a card is sorted:
  ready      the game has the card today
  familiar   every sentence on it, apart from numbers, colors, types and names, is on a card that the game has today
  sentence   nothing on it is in MECHANICS, but at least one sentence is new
  mechanic   it needs something in MECHANICS, which the engine does not have
The sorting is made from the words on the cards. It is an estimate of the work, and says nothing about whether a card would be correct.
"""
from __future__ import annotations

import argparse, collections, gzip, json, re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CARDS = ROOT / "src/main/resources/cards"
FIXTURES = ROOT / "src/test/resources/premodern"

# https://premodernmagic.com/legal-sets, read 2026-12-27. The page has the code NMS for Nemesis; Scryfall has NEM.
SETS = "4ed ice chr hml all mir vis 5ed wth tmp sth exo usg ulg 6ed uds mmq nem pcy inv pls 7ed apc ody tor jud ons lgn scg".split()

# What the engine lacks, and how it is found: a keyword that Scryfall gives the card, or words in its rules text without the reminders.
# The third value is a rough size: S is a rule of its own in one place, M touches casting, zones or combat, L touches how the whole game works.
KEYWORD, TEXT, LAYOUT = "keyword", "text", "layout"
MECHANICS = {
    "cycling": (KEYWORD, "Cycling|Landcycling|Typecycling|Plainscycling|Islandcycling|Swampcycling|Mountaincycling|Forestcycling", "M"),
    "morph": (KEYWORD, "Morph", "L"),
    "threshold": (KEYWORD, "Threshold", "S"),
    "kicker": (KEYWORD, "Kicker", "M"),
    "cumulative upkeep": (KEYWORD, "Cumulative upkeep", "S"),
    "flashback": (KEYWORD, "Flashback", "M"),
    "echo": (KEYWORD, "Echo", "S"),
    "buyback": (KEYWORD, "Buyback", "M"),
    "shadow": (KEYWORD, "Shadow", "S"),
    "flash": (KEYWORD, "Flash", "S"),
    "domain": (KEYWORD, "Domain", "S"),
    "flanking": (KEYWORD, "Flanking", "S"),
    "fading": (KEYWORD, "Fading", "S"),
    "phasing": (TEXT, r"\bphas(?:e|es|ed|ing)\b (?:in|out)\b|\bphasing\b", "L"),
    "storm": (KEYWORD, "Storm", "M"),
    "madness": (KEYWORD, "Madness", "M"),
    "amplify": (KEYWORD, "Amplify", "S"),
    "provoke": (KEYWORD, "Provoke", "S"),
    "double strike": (KEYWORD, "Double strike", "S"),
    "menace": (KEYWORD, "Menace", "S"),
    "scry or surveil": (KEYWORD, "Scry|Surveil", "S"),
    "split card": (LAYOUT, "split", "M"),
    "alternative cost": (TEXT, r"rather than pay (?:this spell's|the|its) mana cost|without paying (?:its|their) mana cost", "M"),
    "choose a creature type": (TEXT, r"(?:choose|chooses|name|names) a creature type|creature type of (?:your|their) choice|chosen creature type", "S"),
    "change creature types": (TEXT, r"become(?:s)? the creature type|every creature type|all creature types|in addition to (?:its|their) other (?:creature )?types", "M"),
    "divided as you choose": (TEXT, r"divided as you choose|distribute", "S"),
    "from outside the game": (TEXT, r"from outside the game", "M"),
    "play from another zone": (TEXT, r"(?:play|cast) (?:it|that card|them|those cards|this card|this creature|lands?|cards?)[^.]*\bfrom (?:your|exile|the top|a graveyard)|you may (?:play|cast) (?:that card|it|the exiled card|those cards)|(?:play|cast) (?:the top card|cards exiled)", "M"),
    "cannot be countered": (TEXT, r"can't be countered", "S"),
    "copy a spell or ability": (TEXT, r"cop(?:y|ies) (?:target|that|this|the) (?:instant|sorcery|spell|activated|ability)|copy (?:it|of that spell)", "M"),
    "two piles": (TEXT, r"\bpiles?\b", "S"),
    "additional phase": (TEXT, r"additional (?:combat|upkeep|main|beginning|untap|draw) (?:phase|step)|(?:combat|main) phases?[^.]* additional", "M"),
}
# Keywords that the engine has today. The other keywords of the pool are above.
KNOWN_KEYWORDS = {"flying", "trample", "first strike", "defender", "haste", "vigilance", "reach", "banding", "shroud", "fear", "plainswalk", "islandwalk",
                  "swampwalk", "mountainwalk", "forestwalk", "rampage n", "protection from color", "enchant creature", "enchant land", "enchant artifact", "enchant permanent",
                  "enchant enchantment", "indestructible", "legendary landwalk"}

NUMBER = r"\b(?:an? additional|zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fifteen|twenty|\d+|x)\b"


def iter_cards(path: Path):
    raw = path.open("rb")
    magic = raw.read(2); raw.seek(0)
    with (gzip.open(raw, "rt", encoding="utf-8") if magic == b"\x1f\x8b" else open(path, encoding="utf-8")) as lines:
        for line in lines:
            line = line.strip().rstrip(",")
            if line.startswith("{"): yield json.loads(line)


def rules_text(card) -> str:
    return card.get("oracle_text") if card.get("oracle_text") is not None else "\n".join(face.get("oracle_text", "") for face in card.get("card_faces", []))


class Words:
    """Turns a sentence into its kind: numbers, colors, types and names do not matter."""

    def __init__(self, type_lines):
        subtypes = {word for line in type_lines for half in line.split(" // ") if "—" in half for word in half.split("—", 1)[1].split()}
        subtypes -= {"Plains", "Island", "Swamp", "Mountain", "Forest", "Wall", "Aura"}
        many = {word + "s" for word in subtypes} | {word[:-1] + "ves" for word in subtypes if word.endswith("f")}
        self.subtypes = re.compile(r"\b(?:" + "|".join(sorted(map(re.escape, subtypes | many), key=len, reverse=True)) + r")\b")

    def kind(self, sentence: str, name: str) -> str:
        text = sentence.replace(name, "~").replace(name.split(",")[0], "~")
        text = re.sub(r"\b[Tt]his (?:creature|artifact|land|enchantment|Aura|permanent|spell|card|token)\b", "~", text)
        text = self.subtypes.sub("TYPE", text)
        text = re.sub(r"\b(?:Plains|Island|Swamp|Mountain|Forest)s?\b", "BASIC", text)
        text = re.sub(r"(?:\{[^}]*\})+", lambda m: "{T}" if m.group() == "{T}" else "MANA", text)
        text = text.lower()
        text = re.sub(r"\b(?:white|blue|black|red|green)\b", "color", text)
        text = re.sub(r"[+-](?:\d+|x)/[+-](?:\d+|x)", "n/n", text)
        text = re.sub(r"\b\d+/\d+\b", "n/n", text)
        text = re.sub(NUMBER, "n", text)
        text = re.sub(r"\ban? ", "a ", text)
        return re.sub(r"\s+", " ", text).strip(" .")

    def kinds(self, card) -> list[str]:
        found = []
        text = re.sub(r"\([^)]*\)", "", rules_text(card))
        for line in text.split("\n"):
            line = line.strip()
            if not line: continue
            parts = [part.strip() for part in line.split(",")]
            if all(self.kind(part, card["name"]) in KNOWN_KEYWORDS for part in parts): continue
            for sentence in re.split(r"(?<=[.])\s+(?=[A-Z~])", line): found.append(self.kind(sentence, card["name"]))
        return [kind for kind in found if kind]


def mechanics_of(card) -> list[str]:
    text, words = re.sub(r"\([^)]*\)", "", rules_text(card)), set(card.get("keywords", []))
    found = []
    for name, (how, what, _) in MECHANICS.items():
        if how == KEYWORD and words & set(what.split("|")): found.append(name)
        if how == TEXT and re.search(what, text, re.I): found.append(name)
        if how == LAYOUT and card.get("layout") == what: found.append(name)
    return found


def load(bulk: Path):
    engine = {card["oracleId"] for card in json.loads((CARDS / "card-data.json").read_text(encoding="utf-8"))}
    pool, sets, known, marked = {}, collections.defaultdict(set), {}, {}
    for card in iter_cards(bulk):
        oracle = card.get("oracle_id")
        if card.get("lang") != "en" or not oracle: continue
        if card["legalities"].get("premodern") in ("legal", "banned"): marked[oracle] = card["legalities"]["premodern"]
        if oracle in engine: known.setdefault(oracle, card)
        if card["set"] in SETS: sets[oracle].add(card["set"]); pool.setdefault(oracle, card)
    if set(marked) != set(pool): sys.exit(f"The sets and Scryfall's own list do not agree about {len(set(marked) ^ set(pool))} cards")
    if len(known) != len(engine): sys.exit(f"{len(engine) - len(known)} cards of the game are not in this file")
    words = Words([card["type_line"] for card in [*pool.values(), *known.values()]])
    familiar = {kind for card in known.values() for kind in words.kinds(card)}
    rows, new = [], collections.Counter()
    for oracle, card in pool.items():
        mechanics = [] if oracle in known else mechanics_of(card)
        unknown = [] if oracle in known else [kind for kind in words.kinds(card) if kind not in familiar]
        group = "ready" if oracle in known else "mechanic" if mechanics else "sentence" if unknown else "familiar"
        if group == "sentence": new.update(set(unknown))
        rows.append({"name": card["name"], "sets": " ".join(sorted(sets[oracle], key=SETS.index)), "banned": marked[oracle] == "banned", "group": group, "mechanics": mechanics, "unknown": unknown})
    return sorted(rows, key=lambda row: row["name"]), new


def main():
    options = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    options.add_argument("--bulk", type=Path, required=True); options.add_argument("--write", action="store_true"); options.add_argument("--sentences", type=int, default=0)
    chosen = options.parse_args(); rows, new = load(chosen.bulk)
    print(len(rows), "cards,", sum(row["banned"] for row in rows), "banned;", dict(collections.Counter(row["group"] for row in rows)))
    print(f"{'mechanic':26}{'size':5}{'cards':>6}{'alone':>7}")
    count = collections.Counter(name for row in rows for name in row["mechanics"]); alone = collections.Counter(row["mechanics"][0] for row in rows if len(row["mechanics"]) == 1)
    for name, number in count.most_common(): print(f"{name:26}{MECHANICS[name][2]:5}{number:6}{alone[name]:7}")
    if missing := [name for name in MECHANICS if not count[name]]: print("not found on any card:", missing)
    for kind, number in new.most_common(chosen.sentences): print(f"{number:5}  {kind}")
    if chosen.write:
        FIXTURES.mkdir(parents=True, exist_ok=True)
        # A field that is left out is empty or false.
        lines = [json.dumps({key: value for key, value in row.items() if value and key != "unknown"}, ensure_ascii=False) for row in rows]
        (FIXTURES / "cards.json").write_text("[\n" + ",\n".join(lines) + "\n]\n", encoding="utf-8", newline="\n")


if __name__ == "__main__": main()
