# Scryfall inventory: Alpha–The Dark

This workflow creates a printing-level metadata inventory for the eight intended sets:
Alpha (`lea`), Beta (`leb`), Unlimited (`2ed`), Arabian Nights (`arn`),
Antiquities (`atq`), Revised (`3ed`), Legends (`leg`) and The Dark (`drk`).

## Data and image policy

- The importer downloads Scryfall's current `default_cards` bulk export and filters to English paper cards in those set codes.
- It stores printing metadata and Scryfall image URI strings in
  `src/main/resources/cards/printings-alpha-the-dark.json`.
- It does **not** download card images. The UI should load the selected printing's
  Scryfall `imageUri` at runtime and display the artist/source credit.
- Bulk downloads belong in `data/scryfall/raw/`; image cache belongs in
  `data/images/cache/`. Both are ignored by Git. Do not commit downloaded
  copyrighted card scans or silently proxy/repackage Scryfall images.
- This generated inventory is distinct from the rules-engine's curated
  `card-data.json` and ability-key files. Do not overwrite those files with
  bulk Oracle text; gameplay data and rules implementation need a reviewed
  import/mapping process.

## Run locally (Python 3.10+)

From the repository root:

```powershell
python scripts/scryfall_inventory.py
```

Force a fresh bulk download:

```powershell
python scripts/scryfall_inventory.py --refresh
```

Check every selected image URI with a throttled HTTP GET request using a small
byte range, validating both HTTP status and an `image/*` content type (100 ms
between requests; can take several minutes):

```powershell
python scripts/scryfall_inventory.py --check-images
```

Or provide an already-downloaded bulk file:

```powershell
python scripts/scryfall_inventory.py --bulk data/scryfall/raw/default-cards.jsonl.gz
```

## Outputs and interpretation

- `src/main/resources/cards/printings-alpha-the-dark.json`: one row per
  selected printing, including Scryfall ID, Oracle ID, set, collector number,
  layout, printed/Oracle metadata, artist and normal image URI.
- `docs/card-inventory-report.json`: printing counts per set, unique names,
  unique Oracle IDs, preview-catalog differences, and missing image URIs.
- Exit code 2 means the inventory was generated but catalog/image-URI gaps
  were detected. Exit code 1 means the import failed.

The default comparison target is the engine's actual `src/main/resources/cards/card-data.json`
(list-shaped JSON), compared by exact English card name. You can override it
with `--catalog`. This is intentionally separate from the GUI preview file,
which may live on an unmerged frontend branch. The report also records unique
Oracle ID counts. This is an inventory audit, not
proof of game legality or completeness of the rules engine. Scryfall bulk data
is refreshed periodically, so preserve the report's source date/metadata when
you run it and repeat the audit after source updates. The importer detects gzip by file
signature rather than relying on a `.gz` suffix.

## Important implementation gap

The existing `CardPrinting` Java record is not yet wired into `CardCatalog`,
and the browser preview catalog contains only card definitions (89 entries at
the time this workflow was added), not printing choices. A separate reviewed
integration step is required to load a printing list, choose the correct set
printing, and render its image URI. This workflow deliberately does not change
Claude-owned Java production code or assume that a matching card name proves
the correct historical printing.
