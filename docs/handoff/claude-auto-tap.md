# Handoff: automatic tapping

- Branch: `feat/claude-auto-tap`
- Base branch: `feat/claude-all-cards` (PR 23). This branch depends on it.

## What works now

- Spells and abilities can be used without tapping lands first. `GameRoom` taps and casts in one command.
- `AutoTap` finds the best way by trying the permanents one by one, and keeping the cheapest way to each part of the cost.
  It avoids, in this order: sacrificing, permanents with a price for being tapped, making more mana than needed, and tapping
  what the player may need for something else (colors for the other cards in the hand, creatures, permanents with other abilities).
- When there is a doubt, the server changes nothing and answers `CONFIRM_PAYMENT`. The player can accept or change what is tapped.
  With full control the player is always asked. Without a doubt it happens at once.
- Tapping first with `ADD_MANA` works as before.
- What triggers when something is tapped, such as City of Brass, goes on the stack above the spell.

`docs/PROTOCOL.md` has the messages, under "Automatic tapping". New: `CONFIRM_PAYMENT`, `taps` in an action and in a decision.

## For the browser client

`app.js` has a plain version: `renderPayment` (the question), `showTaps` (the class `will-tap` marks the cards) and
`state.sentPayload` (the decision that is sent again with `taps`). Dropping a card on the table can send `CAST` as it does now;
the question comes by itself if there is one.

## Known limitations

- Only mana abilities that need no choice are used. Celestial Prism, Channel and similar are up to the player.
- Illusionary Mask must be paid from the mana pool, because the colors spent on X matter.
- The server does not know the player's plans. It counts the colors of the cards in the hand, not which of them will be cast.
- `PAY_COST`, during resolution, still asks for one permanent at a time.
