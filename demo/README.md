# OpenUI demo: a hub with three demos

An **optional** demo for the [OpenUI renderer](../README.md). It is a separate Paper plugin,
`OpenUIDemo`, that shows what a server can build on OpenUI using only its public Java API.
Players arrive in a hub, where a welcome board and three NPCs lead to three demos:

| Demo | Shows | Where |
|---|---|---|
| **The Driftlands** | A game: your own sky island with a quest chain, a merchant, an island menu on **F**, a HUD sidebar and toasts | **Captain Lio**, the sky ferry at the east pier (or `/island`) |
| **The Control Room** | Running a server: live server health, the players online, announcements to everyone, a shared poll | **Nova**, behind the spawn, with the poll board beside her (or `/hub nova`) |
| **The Oracle** | Generative UI: a model writes OpenUI Lang and the wall fills in while it streams | **Orin**, left of the welcome board (or `/hub orin`) |

Each demo also wears its own **theme**, because the look is the server's choice: the hub's
welcome board and guide are `vanilla` (Minecraft's own menu style), the Driftlands `medieval`
(set for the whole world with `setTheme`), the Control Room `cyberpunk`, and the Oracle the
default `burn`. The Control Room's **Look** button switches that one wall through all four
while it is open.

> **The renderer does not need this.** `OpenUI.jar` runs on its own. This plugin depends on
> OpenUI, and OpenUI never depends on it.

## Run it

```bash
./gradlew runDemo -Poffline          # offline test clients, whitelist off (keep it private)
./gradlew runDemo                    # online mode; the vanilla whitelist is on: whitelist add <name>
./gradlew runDemo -Pport=25566       # another port (only applies when the server folder is first created)
./gradlew runDemo -Pdir=build/demo2  # another server folder (default demo-server/)
```

This needs JDK 25. Gradle finds an installed one, or you can point `OUI_JDK` at it. The task:

1. builds `OpenUI.jar` (`:plugin:shadowJar`) and `OpenUIDemo.jar` (`:demo:jar`);
2. downloads Paper 26.3 on the first run and starts it in `demo-server/` (gitignored);
3. on the first start, sets up the hub world: the Mini Hub map if `demo/maps/minihub.zip` exists,
   otherwise an empty void world (see below).

Running it accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA). Join `localhost` with a
vanilla 26.3 client.

### The hub: with the map, or the plaza

The hub is designed for the third-party map **"Mini Hub" from planetminecraft.com** (credit to
its author). It is **not** distributed with this repository. To use it, download it yourself, zip
the world folder and save it as `demo/maps/minihub.zip` (gitignored).

- **With the zip**, `runDemo` copies that world into `demo-server/world` on the first start,
  without the map maker's player data. The NPCs and boards stand in the map's lamp square.
- **Without the zip** (a fresh clone), `runDemo` makes the world an empty void. The plugin sees
  that nobody can stand at the spawn and builds its own **plaza** there, once, from vanilla
  blocks: a sandstone floor around a raised spawn, a railing, walls behind the two boards, a
  wooden pier for Lio, a marked pad under every NPC, and lights. Nothing is built where the NPCs
  open their walls. Falling off the edge takes you back to the spawn without damage.

The plugin decides once per world and stores the decision in the world itself (persistent data
`openuidemo:hub-mode` = `map` or `plaza`). **With a standable spawn it never builds anything**,
so the plaza never lands inside the Mini Hub or any other map. If the spawn spot of an existing
world is inside terrain, the plaza is lifted clear of it and every hub position moves up by the
same amount (`openuidemo:hub-lift`).

The plaza uses the map's coordinates, except for a few spots under `hub.plaza` in the config.
On the plaza, `/demo here` and `/demo board` save to `hub.plaza.<id>`, so the map layout stays
untouched.

### Use it on an existing server

Put both `OpenUI.jar` and `OpenUIDemo.jar` (`demo/build/libs/`) in `plugins/`. The demo creates
a void world named `skyblock` for the islands. The hub goes to the configured spawn of the main
world; if that spot is not standable, the plaza is built there. Set `hub.spawn` and the NPC spots
to a free place first if you don't want that.

## What's in it

| Where | What | OpenUI feature |
|---|---|---|
| Hub | **Welcome board** (`lobby.oui`): what this is, and the three demos as big tiles. "Open it here" opens the Control Room on the board, for you only | A **board**: every player sees and clicks their own copy; `@Open` on a board opens the screen on that board |
| Hub | **Ari**, the hub guide (`hub-guide.oui`): a short tour that ends with a button to each demo | An **NPC** speech bubble (`"bubble"` style and `Dialog`) |
| Hub | **Lio**, the sky ferry (`ferry.oui`) to your island and back | An NPC screen that asks the game where you are (`Query("sb_profile")`) |
| Hub | **Jade**, the emerald trader | An NPC that opens the renderer's bundled `shop.oui` (`oui-size:5x3`) |
| Hub | **Nova**, the Control Room (`control.oui`) | A large NPC wall (`oui-size:5x4`) with tabs |
| Hub | **Poll board** beside Nova (`poll.oui`) | A second board; a vote refreshes every open copy |
| Hub | **Orin**, the Oracle (`oracle.oui`) | An NPC wall with `assistant: true` that a model writes while it streams |
| Driftlands | **Mira**, the island guide (`guide.oui`): an intro, then five quests | A quest chain driven by `Query`/`Mutation` tools |
| Driftlands | **Bram**, the merchant (`merchant.oui`): sell what you carry, or browse a tile grid of supplies | `Grid`/`Tile`, `@Each`, `Mutation("sb_sell")`/`Mutation("sb_buy")` |
| Driftlands | **F**: the island menu (`island.oui`) with stats, the current quest and upgrades | A per-world hotkey screen (`setHotkeyScreen`) |
| Driftlands | A sidebar with coins, island level and the quest (`island-hud.oui`) | A **HUD** (`"hud"` style, `{anchor: "top-right", width: 2, height: 3}`) |
| Everywhere | Name tags with role, rank and a live `!`/`?` quest badge (`hub-tag.oui`, `guide-tag.oui`) | `Nameplate` screens per NPC (`oui-tag:`, `oui-rank:`) |
| Everywhere | Toasts for quest progress, rewards, announcements and polls | `OpenUIPlugin#toast` |

The five Driftlands quests are Timber (6 logs), Stone from Nothing (16 cobblestone), First
Harvest (8 wheat), Open for Business (earn 100 coins) and Room to Grow (one upgrade). Hub players
are in adventure mode, players on their island in survival. Progress is saved in
`plugins/OpenUIDemo/players.yml`.

### The Control Room

Right-click Nova (or `/hub nova`). Four tabs:

- **Live:** TPS, tick time, players online, uptime, memory, a chart of the tick time over the
  last 45 seconds, and a table of the worlds. The tab asks the server again every 2 seconds
  (`Query("cr_live", {on: $tab == "live"}, {…}, $tab == "live" ? 2 : 0)`).
- **Players:** heads of everyone online, a ping chart and a table.
- **News:** admins (`openui.admin`) write a headline (required, at most 32 characters) and a
  message (at most 120) and pick an icon. "Send to everyone" shows a toast to every online
  player and adds it to the feed of the last five announcements. Admins also get Day, Night,
  Clear and Rain buttons. The tools check the permission themselves, so a hand-written screen
  can't get round it.
- **Poll:** one shared question with up to three answers. Each player has one vote and can change
  it; the bars move on every open copy, and each player's own choice is ticked. Admins can clear
  the votes or start a new question.

The poll and the feed are saved in `plugins/OpenUIDemo/control.yml`.

### The Oracle

Right-click Orin (or `/hub orin`). Pick one of the four idea tiles (a live dashboard, a mob quiz,
a trading post, a sign-up form with checked input) or type your own prompt. The model's answer streams
onto Orin's wall, and its buttons work: they go back to the model as the next turn.

- **Live:** when OpenUI has a model (an `anthropic-api-key`, `ANTHROPIC_API_KEY`, or another
  plugin's `setModel`), the Oracle uses it. The top card says **Live model** and its name.
- **Replay:** without a model, the demo sets its own replay model. It matches the request to
  answers written in advance (`demo/src/main/resources/oracle/`), fills in the values you clicked
  or typed, and streams the answer in token-sized chunks with the pauses of a real model. The
  card says **Replay mode**, and every title ends in "(replay)". While the replay model is set,
  it also answers `/oui ask` and the terminal; a request it has no answer for gets a short
  replay notice.

## Commands

| Command | Who | What |
|---|---|---|
| `/island` (`/is`) | Everyone | Fly to your island. It is built on the first visit |
| `/hub` (`/lobby`, `/spawn`) | Everyone | Back to the hub |
| `/hub <npc>` | Everyone | Go to a hub NPC and open their wall (`/hub nova`, `/hub orin`, `/hub lio`) |
| `/demo here <spawn\|npc>` | `openui.admin` | Move the hub spawn or a hub NPC (`ari`, `lio`, `jade`, `nova`, `orin`) to where you stand |
| `/demo board [lobby\|poll]` | `openui.admin` | Hang the welcome board (or the poll board) on the block you look at |
| `/demo reset` | `openui.admin` | Start your Driftlands progress over |
| `/demo break [x y z]` | `openui.admin` | Test hook: break a block the way a player would |

From the console or RCON, put `as:<player>` first, for example `demo as:Steve reset` or
`hub as:Steve nova`.

## Configuration

`plugins/OpenUIDemo/config.yml` (new keys are added to an older file on start):

- **`skins.<npc>`:** a Java player name, or a default skin such as `default:kai` or
  `default:noor:slim`. If it's empty, OpenUI's `npc-skin` is used, and otherwise each NPC's own
  default look.
- **`hub.spawn`:** `"x y z yaw"` of the arrival point.
- **`hub.light-radius`:** the radius around the spawn that is lit once with invisible light
  blocks (map only; the plaza has its own lights).
- **`hub.npcs.<id>`:** each NPC's `screen`, `name`, `role`, `rank`, `icon`, optional `tag`
  (name tag screen) and `size` (wall size), and its position `at: "x y z yaw"`.
- **`hub.board`, `hub.poll`:** `at: "x y z face"` (the block the board hangs on and the side it
  faces), `columns` and `rows`.
- **`hub.plaza.<id>`:** spots that differ on the plaza (`spawn`, an NPC id, `lobby` or `poll`),
  in the same format, without the lift.

## How it uses the renderer (public API only)

The demo is compiled with `compileOnly(project(":plugin"))`, declares `depend: [OpenUI]` and uses
only public methods of `dev.oui.paper.OpenUIPlugin`. Every bit of UI is OpenUI Lang, in
`demo/src/main/resources/screens/` and `oracle/`.

| Call | Used for |
|---|---|
| `installScreen(name, in, true)` | Copying its screens into `plugins/OpenUI/screens/` |
| `spawnNpc(at, screen, name, skin, role, icon)` | Spawning the hub and island NPCs, plus the scoreboard tags `oui-size:`, `oui-rank:` and `oui-tag:` |
| `openNpc(player, npc, screen)` | `/hub <npc>`: opening the NPC's wall for the player who walked up |
| `placeBoard(name, screen, block, face, cols, rows)` | Hanging the welcome board and the poll board |
| `registerTool(name, description, tool)` | The data and actions its screens use: `sb_*` (Driftlands), `cr_*` (Control Room) and `oracle_mode` |
| `setModel(model)`, `hasModel()`, `modelName()` | The Oracle: live or replay, and which model answers |
| `setHotkeyScreen("skyblock", "island")` | Making **F** open the island menu in the Driftlands |
| `hud(player, "island-hud")` / `hud(player, null)` | The island sidebar |
| `setTheme(player, "medieval")` / `setTheme(player, null)` | The look of everything a player sees in the Driftlands; the other demos name their theme in the screen (`{theme: "vanilla"}`) |
| `toast(player, title, text, icon)` | Quest, reward, sale, upgrade, announcement and poll messages |
| `refresh(player)` | Running the screens' queries again when the game state changes; a vote refreshes every online player |

The Control Room tools, as their descriptions give them:

| Tool | Kind | Shape |
|---|---|---|
| `cr_live` | Query | `{}` → `{tps, tpsTone, mspt, msptTone, memUsed, memMax, memPct, online, max, uptime, worlds: [{name, players, entities, chunks}], history: [{label, ms, tone}]}` |
| `cr_players` | Query | `{}` → `{count, max, avgPing, players: [{name, world, ping, health, mode}]}` |
| `cr_feed` | Query | `{}` → `{admin, empty, items: [{title, text, icon, by, ago}]}` |
| `cr_broadcast` | Mutation (admin) | `{title ≤ 32, text? ≤ 120, icon?}`: a toast for everyone, added to the feed |
| `cr_poll` | Query | `{}` → `{question, total, voted, mine, admin, options: [{id, label, votes, pct, mine}]}` |
| `cr_vote` | Mutation | `{option}`: casts or changes the viewer's vote |
| `cr_poll_new` | Mutation (admin) | `{question, a, b, c?, d?}`: a new poll, votes cleared |
| `cr_poll_reset` | Mutation (admin) | `{}`: clears every vote |

A failed mutation returns `{ok: false, message}` and tells the player why. A screen reads data
with a query, and a button changes it through a mutation:

```
poll = Query("cr_poll", {}, {question: "", total: 0, options: []})
vote = Mutation("cr_vote", {option: $opt})
pick = Button(o.label, Action([@Set($opt, o.id), @Run(vote), @Run(poll)]), "secondary")
```

## Files

```
demo/
  build.gradle.kts            compileOnly against :plugin and :lang
  maps/README.txt             where to put minihub.zip (the zip itself is gitignored)
  src/main/java/dev/oui/demo/
    DemoPlugin.java           hub setup (map or plaza), NPCs, boards, commands
    Plaza.java                the plaza built when there is no hub map
    ControlRoom.java          the Control Room: live stats, players, announcements, poll
    Oracle.java               the Oracle: live model or replay
    Driftlands.java           the sky islands: quests, market, tools, HUD, toasts
    Quests.java, Market.java, Upgrades.java, Profile.java
  src/main/resources/
    plugin.yml, config.yml
    screens/                  lobby, hub-guide, hub-tag, control, poll, oracle, ferry, guide,
                              guide-tag, merchant, island, island-hud
    oracle/                   the written answers for replay mode
```
