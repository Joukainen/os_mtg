"""Writes the data of the cards that are only for Premodern, from a bulk file of Scryfall ("default cards").

    python -I scripts/premodern_cards.py <bulk file>

The names and the ability keys are written by hand in premodern-ability-keys.json, without rules text for a new card. This fills in
the rules text of new cards, checks that of the others, and writes premodern-card-data.json and the copy for the browser.
"""
import gzip
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources"
KEYS, DATA, BROWSER = ROOT / "cards/premodern-ability-keys.json", ROOT / "cards/premodern-card-data.json", ROOT / "static/data/premodern-cards.json"


def read_bulk(path):
    raw = pathlib.Path(path).read_bytes()
    text = (gzip.decompress(raw) if raw[:2] == b"\x1f\x8b" else raw).decode("utf-8")
    lines = (line.strip().rstrip(",") for line in text.splitlines())
    return (json.loads(line) for line in lines if line.startswith("{"))


def write(path, text):
    path.write_text(text, encoding="utf-8", newline="\n")


def joined(card):
    """A split card has the cost of both halves outside the stack (CR 709.4b). Its text gets a line with the name and the cost above each half."""
    if card["layout"] == "split":
        card["oracle_text"] = "\n".join(f'{half["name"]} {half["mana_cost"]}\n{half["oracle_text"]}' for half in card["card_faces"])
        card["mana_cost"] = card["mana_cost"].replace(" // ", "")
    return card


def main():
    keys = {card["name"]: card for card in json.loads(KEYS.read_text(encoding="utf-8"))}
    found = {}
    for card in read_bulk(sys.argv[1]):
        if card.get("name") in keys and card["lang"] == "en" and card["layout"] in ("normal", "split"):
            found.setdefault(card["name"], joined(card))
    missing = sorted(set(keys) - set(found))
    if missing:
        sys.exit("Not in the bulk file: " + ", ".join(missing))
    data, browser, changed = [], [], []
    for name in sorted(keys):
        card, own = found[name], keys[name]
        if own.setdefault("oracleText", card["oracle_text"]) != card["oracle_text"]:
            changed.append(name)
        entry = {"name": name, "oracleId": card["oracle_id"], "manaCost": card["mana_cost"], "typeLine": card["type_line"], "colors": card["colors"]}
        entry.update({part: card[part] for part in ("power", "toughness") if part in card})
        data.append(entry)
        browser.append({**entry, "oracleText": own["oracleText"], "abilities": own["abilities"]})
    # A changed rules text means that somebody must look at the ability keys, so it is not taken in by itself.
    if changed:
        sys.exit("The rules text has changed: " + ", ".join(changed))
    ordered = [{"name": name, "oracleText": keys[name]["oracleText"], "abilities": keys[name]["abilities"]} for name in sorted(keys)]
    write(KEYS, json.dumps(ordered, ensure_ascii=False, indent=2) + "\n")
    write(DATA, "[\n" + ",\n".join("  " + json.dumps(entry, ensure_ascii=False) for entry in data) + "\n]\n")
    write(BROWSER, json.dumps({"schemaVersion": 1, "source": "src/main/resources/cards/premodern-{card-data,ability-keys}.json", "cardCount": len(browser),
                               "cards": browser}, ensure_ascii=False, indent=2) + "\n")
    print(len(data), "cards")


main()
