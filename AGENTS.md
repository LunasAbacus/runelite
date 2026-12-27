# OWO plugin guidelines

- Prefer a state machine built on `OwoLogic<State>`. See `AgilityCourse` and `CalcifiedRocks` in `runelite-client/src/main/java/net/runelite/client/owo/logics/` for examples.
- Vary the delay between every pair of actions. After a game state update, wait a variable amount of time before acting on it.
- Always specify a nonzero click radius unless timing is critical, as with prayer switching.
- For non-time-critical operations, call `shouldRandomIdle` with the appropriate `TaskIntensity` (`LOW`, `MEDIUM`, or `HIGH`). If it returns a positive number of ticks, wait that many ticks before continuing.
