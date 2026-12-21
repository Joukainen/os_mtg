# Scryfall inventory: Alpha–The Dark

This workflow creates a printing-level metadata inventory for the eight intended sets:
Alpha (`lea`), Beta (`leb`), Unlimited (`2ed`), Arabian Nights (`arn`),
Antiquities (`atq`), Revised (`3ed`), Legends (`leg`) and The Dark (`drk`).

## Data and image policy

- The importer downloads Scryfall's current `default_cards` bulk export and filters to English paper cards in those set codes.
- It stores printing metadata and Scryfall image URI strings in
  `src/main/resources/cards/printings-alpha-the-dark.json`.
- It does **not** store rules text. The engine's own card files are the only source of
  rules text, so the two cannot drift apart.
- It does **not** download card images. See "Image plan" below.
- Bulk downloads belong in `data/scryfall/raw/`; image cache belongs in
  `data/images/cache/`. Both are ignored by Git. Never commit card images.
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

## Default printing

Every historical printing is kept as its own row. `isDefaultPrinting` is true on exactly one
printing of each card (by Oracle ID), and the client shows that one unless the player chooses another:

1. The earliest set wins, in this order: Alpha, Beta, Unlimited, Arabian Nights, Antiquities,
   Revised, Legends, The Dark.
2. Within that set, the lowest collector number wins. Numbers are compared as numbers, so 9 comes
   before 80. A plain number comes before a suffixed one: 11 before 11†, and 80a before 80b.

Mishra's Factory is shown as Antiquities 80a, and 80b, 80c and 80d stay available. The report lists
every such choice in `defaultsChosenAmongVariants`. The rule only decides what is shown first; it
says nothing about which variant is rarer or more correct.

## Image plan

The plan is to fetch each needed image once, in a controlled way, keep it in a local cache, and use
the cache during play. No network calls for images should be needed in the middle of a game.
**This is not built yet.** `imageUri` only tells where the image can be fetched.

What Scryfall's documentation says, as shown in web search results on 2026-12-21. Scryfall refused
automated reading of the pages, so **a person must read them before the cache is built**:

| Topic | Statement | Page |
|---|---|---|
| Purpose | Data and images are provided under the Wizards of the Coast Fan Content Policy, for Magic software, research and community content. Access to the data may not be put behind a paywall. | [API](https://scryfall.com/docs/api) |
| Rate limits | `api.scryfall.com` has hard limits. Files on `*.scryfall.io`, where the images are, have none, but abuse can lead to a block. | [Rate limits](https://scryfall.com/docs/api/rate-limits) |
| Bulk data | Use the bulk files to look up many cards or images. | [Rate limits](https://scryfall.com/docs/api/rate-limits) |
| Caching | Cache downloaded data for at least 24 hours. Large or popular applications are asked to download and serve their own copy of the images. | [Rate limits](https://scryfall.com/docs/api/rate-limits) |
| Image use | Do not cover or crop the copyright or artist name. Do not distort, blur, recolor or watermark. Do not imply that someone else made the card. | [Images](https://scryfall.com/docs/api/images) |
| Artist credit | If the art crop is used, show the artist and copyright elsewhere in the same interface. | [Images](https://scryfall.com/docs/api/images) |
| Fan content | It must be free, without required payment, subscription or email registration. | [Fan Content Policy](https://company.wizards.com/en/legal/fancontentpolicy) |

Being technically allowed to cache is not a legal permission to host or redistribute the images
publicly. Scryfall does not own the card images, and we found no statement that settles public
redistribution.

Open points:

- **Owner's decision:** may the game be distributed or hosted publicly with card images, or do the
  images stay in each player's local cache?
- Ask Scryfall, and check Wizards' policy, before any public distribution.
- Do not build an image proxy before this is settled.
- Never remove the artist or source credit.

## Outputs and interpretation

- `src/main/resources/cards/printings-alpha-the-dark.json`: one row per
  selected printing, including Scryfall ID, Oracle ID, set, collector number,
  layout, mana cost, type, colors, power/toughness, artist, normal image URI and
  `isDefaultPrinting`.
- `docs/card-inventory-report.json`: printing counts per set, unique names,
  unique Oracle IDs, defaults chosen among variants, preview-catalog differences, and
  missing image URIs. It never contains local folder names.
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

The committed files come from the bulk file downloaded on 2026-12-21. All 1,831 image URIs were
checked then; that result was carried over when the files were rebuilt from the same bulk file, because
the URIs did not change.

## Important implementation gap

The existing `CardPrinting` Java record is not yet wired into `CardCatalog`,
and the browser preview catalog contains only card definitions (89 entries at
the time this workflow was added), not printing choices. A separate reviewed
integration step is required to load the printing list, show the default
printing, let players choose another, and render the cached image. This workflow deliberately does not change
Claude-owned Java production code or assume that a matching card name proves
the correct historical printing.
