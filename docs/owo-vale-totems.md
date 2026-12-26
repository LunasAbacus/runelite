# OWO Vale Totems

Select `VALE_TOTEMS` in Owo's logic setting. Start at the Auburnvale bank.
Complete the Vale Totems miniquest first. This implementation requires 55
Fletching and 45 Agility, uses pre-made maple longbows (u), and follows the
clockwise eight-site route using a log balance and the Nemus Retreat bank wall.

Each half starts with **4 maple logs and at least 16 maple longbows (u)**. Carry a knife
or equip a fletching knife. Keep run enabled and enable Escape to close bank
interfaces in the game settings. Leave at least 20 inventory slots available
for supplies. No bow strings or log basket are used.

## Banking and menu setup

- Put maple logs and maple longbows (u) next to each other in a visible bank
  tab, preferably the first row. Placeholders help keep them there. Exact slots
  do not matter; items are located by ID. Avoid scrolling them off-screen.
- Set bank withdrawal mode to **Item**, not Note.
- Use **Withdraw-X** once to save **16**, then select bank quantity **1**.
  Verify that Shift-click on maple longbows (u) withdraws 16 without a prompt.
  Shift-deposit **Deposit-All** is only used for excess maple logs.
  One command clicks the missing logs first, then Shift-clicks bows once
  if fewer than 16 remain. Leftover bows stay in the inventory. The bank
  closes after the inventory confirms enough supplies for four sites.
- Keep Bank as left-click on bankers, booths and the bank buffalo. Keep the
  default Build, Carve, Decorate, Claim and shortcut actions on left-click.
  Carving uses keys 1–5 while the animal choice prompt is visible.

After site 4, the route restocks at Nemus Retreat, crosses the wall and heads
directly south to site 5. The wiki marker labels number
navigation clicks rather than totems; the internal game site IDs also have a
different order. Both are mapped explicitly.

## Behavior and limits

Carving reads each site's current spirit varbits and excludes animals already
carved. Decoration progress must reach four before moving on. Offerings are
claimed when revisiting an incomplete/depleted site and kept in inventory.
Players can rummage through offerings manually. Already completed totems are skipped.
Ent trail chasing and scenery admiration are not implemented.

Keep the inventory and chatbox visible and the camera zoomed out enough to see
totems and shortcuts. If a target is obscured, check the Owo debug text and
adjust the camera. The logic pauses on missing supplies, unexpected bank state,
session changes, or prolonged lack of progress. Return to Auburnvale bank and
reselect the logic to restart. Starting halfway around the loop is unsupported.

Production sources compile against the locally cached dependencies. Regression
tests cover site ordering, the halfway restock, shortcut branching, carved-animal
encoding, and stock arithmetic. An in-game lap is still needed to validate
clicks, camera visibility, and shortcut landing tiles. Full Gradle validation
was blocked by the host cache permissions and unavailable dependencies in a
fresh writable Gradle cache.

Route reference:
https://oldschool.runescape.wiki/w/Vale_Totems/Strategies

Marker reference:
https://oldschool.runescape.wiki/?title=Module:Tile_markers/Vale_Totem_Optimal_Route.json&action=raw&ctype=application%2Fjson
