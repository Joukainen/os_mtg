#!/usr/bin/env python3
"""Build an Alpha–The Dark printing inventory from Scryfall's official bulk data.

Only metadata and Scryfall image URIs are written to the repository resource tree.
Downloaded bulk data and optional image cache remain under ignored data/scryfall/.
"""
from __future__ import annotations

import argparse
import gzip
import io
import json
import re
import sys
import time
import urllib.request
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
# The order decides which set a card is shown from by default.
SET_PRIORITY = ("lea", "leb", "2ed", "arn", "atq", "3ed", "leg", "drk")
SETS = set(SET_PRIORITY)
BULK_META = "https://api.scryfall.com/bulk-data"
USER_AGENT = "OS-SWE-MTG-CardInventory/1.0 (local metadata importer)"
EXCLUDED_LAYOUTS = {"token", "double_faced_token", "emblem", "planar", "scheme", "vanguard", "art_series"}


def get_json(url: str):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as response:
        return json.load(response)


def download_bulk(destination: Path, force: bool) -> Path:
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists() and not force:
        return destination
    metadata = get_json(BULK_META)
    item = next((x for x in metadata.get("data", []) if x.get("type") == "default_cards"), None)
    if not item:
        raise RuntimeError("Scryfall bulk-data response has no default_cards entry")
    uri = item.get("jsonl_download_uri") or item.get("download_uri")
    if not uri:
        raise RuntimeError("default_cards entry has no download URI")
    req = urllib.request.Request(uri, headers={"User-Agent": USER_AGENT, "Accept": "application/gzip, application/json"})
    with urllib.request.urlopen(req, timeout=180) as response, destination.open("wb") as output:
        while chunk := response.read(1024 * 1024):
            output.write(chunk)
    return destination


def iter_cards(path: Path):
    # Detect gzip from its magic bytes, not the filename suffix.
    with path.open("rb") as raw:
        magic = raw.read(2)
        raw.seek(0)
        binary = gzip.GzipFile(fileobj=raw) if magic == bytes((31, 139)) else raw
        with io.TextIOWrapper(binary, encoding="utf-8") as stream:
            first = stream.read(1)
            stream.seek(0)
            if first == "[":
                yield from json.load(stream)
            else:
                for line_no, line in enumerate(stream, 1):
                    if line.strip():
                        try:
                            yield json.loads(line)
                        except json.JSONDecodeError as exc:
                            raise RuntimeError(f"Invalid JSONL at line {line_no}: {exc}") from exc


def load_catalog(path: Path):
    """Return catalog rows by name from a JSON list, or from an object with a "cards" list."""
    if not path.exists():
        print(f"WARNING: catalog not found, so every card is reported as missing from it: {path}", file=sys.stderr)
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise RuntimeError(f"Invalid JSON in {path}: {exc}") from exc
    rows = data.get("cards") if isinstance(data, dict) else data
    if not isinstance(rows, list):
        raise RuntimeError(f"Unsupported catalog structure in {path}: expected a list or an object with a \"cards\" list")
    if any(not isinstance(row, dict) or not row.get("name") for row in rows):
        raise RuntimeError(f"Every card in {path} must be an object with a name")
    return {row["name"]: row for row in rows}


def image_uri(card):
    images = card.get("image_uris") or {}
    if images.get("normal"):
        return images["normal"]
    for face in card.get("card_faces") or []:
        uri = (face.get("image_uris") or {}).get("normal")
        if uri:
            return uri
    return None


def collector_key(printing):
    """Order collector numbers by number, then plain before suffixed: 9, 11, 11†, 80a, 80b."""
    number = printing["collectorNumber"] or ""
    match = re.fullmatch(r"(\d+)(.*)", number)
    if not match:
        raise RuntimeError(f"Unexpected collector number {number!r} for {printing['name']} ({printing['setCode']})")
    return int(match.group(1)), match.group(2)


def mark_default_printings(printings):
    """Set isDefaultPrinting on exactly one printing of each card: the earliest set, then the lowest collector number."""
    defaults = {}
    for row in printings:
        key = (SET_PRIORITY.index(row["setCode"]), collector_key(row))
        if row["oracleId"] not in defaults or key < defaults[row["oracleId"]][0]:
            defaults[row["oracleId"]] = (key, row)
    for row in printings:
        row["isDefaultPrinting"] = defaults[row["oracleId"]][1] is row


def default_variants(printings):
    """List the cards whose default was chosen among several printings in the same set."""
    result = []
    for row in printings:
        if not row["isDefaultPrinting"]:
            continue
        others = [x for x in printings if x is not row
                  and x["oracleId"] == row["oracleId"] and x["setCode"] == row["setCode"]]
        if others:
            result.append({"name": row["name"], "setCode": row["setCode"], "default": row["collectorNumber"],
                           "alternatives": [x["collectorNumber"] for x in sorted(others, key=collector_key)]})
    return sorted(result, key=lambda x: x["name"])


def display_path(path: Path):
    """A path for the committed report. It never shows folders outside the repository."""
    resolved = path.resolve()
    return resolved.relative_to(ROOT).as_posix() if resolved.is_relative_to(ROOT) else path.name


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bulk", type=Path, help="Use an existing Scryfall bulk file instead of downloading")
    parser.add_argument("--refresh", action="store_true", help="Download a fresh bulk file even if cached")
    parser.add_argument("--check-images", action="store_true", help="Check image URLs with throttled HTTP requests")
    parser.add_argument("--catalog", type=Path, help="Catalog JSON to compare (default: src/main/resources/cards/card-data.json)")
    args = parser.parse_args()

    raw_dir = ROOT / "data/scryfall/raw"
    bulk = args.bulk or raw_dir / "default-cards.jsonl.gz"
    if not args.bulk:
        download_bulk(bulk, args.refresh)
    if not bulk.exists():
        raise SystemExit(f"Bulk file not found: {bulk}")

    counts = Counter()
    selected = []
    excluded_layouts = Counter()
    for card in iter_cards(bulk):
        set_code = (card.get("set") or "").lower()
        if set_code not in SETS or card.get("lang") != "en" or "paper" not in (card.get("games") or []):
            continue
        layout = card.get("layout") or "unknown"
        if layout in EXCLUDED_LAYOUTS:
            excluded_layouts[layout] += 1
            continue
        counts[set_code] += 1
        selected.append({
            "scryfallId": card.get("id"),
            "oracleId": card.get("oracle_id"),
            "name": card.get("name"),
            "setCode": set_code,
            "setName": card.get("set_name"),
            "collectorNumber": card.get("collector_number"),
            "releasedAt": card.get("released_at"),
            "language": card.get("lang"),
            "layout": layout,
            "manaCost": card.get("mana_cost"),
            "typeLine": card.get("type_line"),
            "printedTypeLine": card.get("printed_type_line"),
            "colors": card.get("colors") or [],
            "power": card.get("power"),
            "toughness": card.get("toughness"),
            "artist": card.get("artist"),
            "imageUri": image_uri(card),
        })

    selected.sort(key=lambda x: (x["setCode"], x["collectorNumber"] or "", x["name"] or ""))
    mark_default_printings(selected)
    names = {x["name"] for x in selected}
    oracle_ids = {x["oracleId"] for x in selected if x["oracleId"]}
    catalog_path = args.catalog or ROOT / "src/main/resources/cards/card-data.json"
    catalog = load_catalog(catalog_path)
    catalog_names = set(catalog)
    missing_in_catalog = sorted(names - catalog_names)
    catalog_not_in_pool = sorted(catalog_names - names)
    no_image = [x for x in selected if not x["imageUri"]]
    report = {
        "source": "Scryfall default_cards bulk data",
        "scope": {"sets": sorted(SETS), "language": "en", "game": "paper",
                  "excludedLayouts": sorted(EXCLUDED_LAYOUTS)},
        "bulkFile": bulk.name,
        "comparisonCatalog": display_path(catalog_path),
        "countsBySet": {code: counts[code] for code in sorted(SETS)},
        "printingCount": len(selected),
        "uniqueNameCount": len(names),
        "uniqueOracleIdCount": len(oracle_ids),
        "defaultPrintingCount": sum(x["isDefaultPrinting"] for x in selected),
        "defaultsChosenAmongVariants": default_variants(selected),
        "excludedSpecialLayoutsByType": dict(sorted(excluded_layouts.items())),
        "missingImageCount": len(no_image),
        "missingImagePrintings": [{"name": x["name"], "setCode": x["setCode"],
                                   "collectorNumber": x["collectorNumber"]} for x in no_image],
        "previewCatalogCount": len(catalog),
        "inPoolButMissingFromPreviewCatalog": missing_in_catalog,
        "previewCatalogNotFoundInPool": catalog_not_in_pool,
        "imageUrlChecks": "not requested",
    }

    if args.check_images:
        import urllib.error
        failures = []
        checked = 0
        content_types = Counter()
        for row in selected:
            uri = row["imageUri"]
            if not uri:
                continue
            # A ranged GET is more representative than HEAD for image CDNs.
            req = urllib.request.Request(
                uri, headers={"User-Agent": USER_AGENT, "Range": "bytes=0-31"})
            try:
                with urllib.request.urlopen(req, timeout=20) as response:
                    content_type = response.headers.get("Content-Type", "").split(";", 1)[0].lower()
                    content_types[content_type or "missing"] += 1
                    if response.status < 200 or response.status >= 400 or not content_type.startswith("image/"):
                        failures.append({"name": row["name"], "setCode": row["setCode"],
                                         "collectorNumber": row["collectorNumber"],
                                         "status": response.status, "contentType": content_type})
            except (urllib.error.URLError, TimeoutError) as exc:
                failures.append({"name": row["name"], "setCode": row["setCode"],
                                 "collectorNumber": row["collectorNumber"], "error": str(exc)})
            checked += 1
            time.sleep(0.1)
        report["imageUrlChecks"] = {
            "checked": checked, "failures": failures,
            "contentTypes": dict(sorted(content_types.items())),
            "method": "GET with Range: bytes=0-31; validates HTTP status and image/* Content-Type"
        }

    output_dir = ROOT / "src/main/resources/cards"
    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / "printings-alpha-the-dark.json").write_text(
        json.dumps({"schemaVersion": 1, "printings": selected}, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8", newline="\n")
    report_path = ROOT / "docs/card-inventory-report.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    print(f"\nWrote metadata: {output_dir / 'printings-alpha-the-dark.json'}")
    print(f"Wrote report:   {report_path}")
    print("No card image files were downloaded or added to Git.")
    if no_image or missing_in_catalog or catalog_not_in_pool:
        return 2
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
