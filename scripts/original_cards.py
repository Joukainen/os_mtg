"""Writes where the pictures of the first printings are, for players who choose them: which printings, and who painted them.

The pictures themselves are never fetched here and are not in this repository. Usage, with the bulk file "Default Cards" from Scryfall:
    python scripts/original_cards.py path/to/default-cards.jsonl.gz
"""
import gzip
import json
import re
import sys
from pathlib import Path

SETS = ["lea", "leb", "2ed", "arn", "atq", "3ed", "leg", "drk", "fem"]
DATA = Path(__file__).resolve().parent.parent / "src/main/resources/static/data"
BASICS = {"Plains", "Island", "Swamp", "Mountain", "Forest"}


def names():
    catalog = json.loads((DATA / "card-catalog-preview.json").read_text("utf-8"))["cards"]
    more = json.loads((DATA / "fallen-empires-cards.json").read_text("utf-8"))
    more = more["cards"] if isinstance(more, dict) else more
    return {card["name"] for card in catalog + more}


def main(path):
    wanted, found = names(), {}
    for line in gzip.open(path, "rt", encoding="utf-8"):
        if not any(f'"set":"{code}"' in line for code in SETS):
            continue
        card = json.loads(line.strip().rstrip(","))
        if card["set"] in SETS and card["lang"] == "en" and card["name"] in wanted and "image_uris" in card:
            found.setdefault(card["name"], []).append(card)
    missing = wanted - found.keys()
    if missing:
        sys.exit(f"No printing found for {sorted(missing)}")
    result = {}
    for name in sorted(found):
        # Beta has three pictures of each basic land, and Alpha two.
        cards = [card for card in found[name] if name not in BASICS or card["set"] == "leb"]
        first = min(SETS.index(card["set"]) for card in cards)
        # A sign behind the number is a misprint or another variant of the same picture.
        cards = sorted((card for card in cards if card["set"] == SETS[first] and re.fullmatch(r"\d+[a-z]?", card["collector_number"])),
                       key=lambda card: (int(re.match(r"\d+", card["collector_number"])[0]), card["collector_number"]))
        printings = []
        for card in cards:
            address, identity = card["image_uris"]["normal"], card["id"]
            start = f"https://cards.scryfall.io/normal/front/{identity[0]}/{identity[1]}/{identity}.jpg"
            # The page puts the address together in the same way, so it must be the one that Scryfall gave.
            if not re.fullmatch(re.escape(start) + r"\?\d+", address):
                sys.exit(f"Unexpected address for {name}: {address}")
            printings.append([identity, int(address.rsplit("?", 1)[1]), card["artist"], card["set_name"]])
        result[name] = printings
    lines = ",\n".join(f"{json.dumps(name, ensure_ascii=False)}: {json.dumps(printings, ensure_ascii=False, separators=(',', ':'))}" for name, printings in result.items())
    (DATA / "original-cards.json").write_text("{\n" + lines + "\n}\n", "utf-8", newline="\n")
    print(len(result), "cards,", sum(map(len, result.values())), "printings")


if __name__ == "__main__":
    main(sys.argv[1])
