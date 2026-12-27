"""Writes the data of the cards of Fallen Empires, from the answer of Scryfall to the search "set:fem".

    python -I scripts/fallen_empires_cards.py <file from https://api.scryfall.com/cards/search?q=set%3Afem&unique=cards&order=name>

The names and the ability keys are written by hand in fallen-empires-ability-keys.json, without rules text for a new card. This fills in
the rules text of new cards, checks that of the others, and writes fallen-empires-card-data.json and the copy for the browser.
"""
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources"
KEYS, DATA = ROOT / "cards/fallen-empires-ability-keys.json", ROOT / "cards/fallen-empires-card-data.json"
BROWSER = ROOT / "static/data/fallen-empires-cards.json"


def write(path, text):
    path.write_text(text, encoding="utf-8", newline="\n")


def main():
    keys = {card["name"]: card for card in json.loads(KEYS.read_text(encoding="utf-8"))}
    answer = json.loads(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8"))
    found = {card["name"]: card for card in (answer["data"] if isinstance(answer, dict) else answer) if card["set"] == "fem"}
    if set(keys) != set(found):
        sys.exit("Not the same cards: " + ", ".join(sorted(set(keys) ^ set(found))))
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
    write(BROWSER, json.dumps({"schemaVersion": 1, "source": "src/main/resources/cards/fallen-empires-{card-data,ability-keys}.json", "cardCount": len(browser),
                               "cards": browser}, ensure_ascii=False, indent=2) + "\n")
    print(len(data), "cards")


main()
