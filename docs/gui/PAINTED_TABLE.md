# The painted table: a proposal for the look of the game

This is one proposal for the owner to compare with the other work on the look. It is an addition: "Plain table" in the
menu at the top shows the table as it was, and nothing in the rules or the network messages is changed.

![Blocking](painted-table/block.jpg)
![1280 x 720](painted-table/savannah-1280x720.jpg)
![Phone](painted-table/phone.jpg)

## What it does

- The five battlefield paintings of the project (`assets/battlefields` on `feat/claude-owner-art`) lie behind the game. Each player chooses one.
- The frame of a card has the colors of its mana. A small piece of the same paintings is its picture, with a sign for the kind of
  card. No card art and no logos are used.
- The whole table fits on the screen. Lands and mana artifacts stand at the player's own edge, and the rest in front of them. Cards get
  smaller, and then overlap, when there are many.
- The line across the middle shows the steps of the turn. The marks above a step are stops in the opponent's turn, and those below it in
  your own. They use `SET_AUTOMATION`, which the server already had.
- Blockers can be chosen by clicking your creature and then the attacker. The lists are still there.

## Motion

What other games do, and what their players say, gave these rules:

- Show why something happens: a line from a spell to its target and from a blocker to its attacker, and a card that travels from where it was.
- Keep it short. Moving a card takes 170 to 340 ms, and a blow 420 ms. Only the opponent's spell (1.6 s) and the change of turn (1.1 s) stay longer, so that they can be read.
- Never stop a click, and never wait for an animation.
- Let the player turn it off: "Animations" in the menu at the top, and always off when the computer asks for less motion.

Sources: [animation duration, Nielsen Norman Group](https://nngroup.com/articles/animation-duration),
[the interface of MTG Arena, MTG Arena Zone](https://mtgazone.com/arena-hot-keys-and-interface-guide-simplify-your-game-with-these-easy-tricks/),
[combat clarity on MTG Arena, Wizards of the Coast](https://magic.wizards.com/en/news/mtg-arena/we-put-battles-on-mtg-arena-what-was-that-like).

## Where it is

`css/painted.css` and `js/painted.js`. `js/app.js` calls `window.painted` in a few places and works without it.

## Not tested

A real phone, a screen reader, and a game between two people.
