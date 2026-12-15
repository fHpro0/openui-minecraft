<div align="center">

# OpenUI for Minecraft

### Generative UI that lives inside the world.

**A server-side renderer for [OpenUI Lang](https://www.openui.com) on Paper.**<br>
Write a screen by hand or let an LLM stream one, and it appears as a wall in Minecraft.<br>
Players aim with the crosshair and click. No mod. No resource pack.

![Paper API 1.21.11+](https://img.shields.io/badge/Paper_API-1.21.11%2B-2f6fd1)
![Tested on Paper 26.3](https://img.shields.io/badge/tested_on-Paper_26.3-2f6fd1)
![Java 21 bytecode, built with JDK 25](https://img.shields.io/badge/Java-21_bytecode_%C2%B7_JDK_25_build-b07219)
![Spec fixtures 59 of 59](https://img.shields.io/badge/spec_fixtures-59_%2F_59-3c8527)
![Interaction replays 12 of 12](https://img.shields.io/badge/interaction_replays-12_%2F_12-3c8527)

<a href="https://www.burnthechat.com/leaderboard/?project=d80cbcf2-aaee-499f-beb1-f151a0f652da&amp;utm_source=copy&amp;utm_medium=social&amp;utm_campaign=burn_the_chat&amp;utm_content=d80cbcf2-aaee-499f-beb1-f151a0f652da"><img src="https://img.shields.io/badge/%F0%9F%94%A5_Vote_for_this_build-on_Burn_The_Chat-e2241b?style=for-the-badge&labelColor=140d0a" height="44" alt="Vote for this build on Burn The Chat"></a>
&nbsp;
<a href="https://github.com/fHpro0/openui-minecraft/releases/latest/download/OpenUI.jar"><img src="https://img.shields.io/badge/Download-OpenUI.jar-3c8527?style=for-the-badge&labelColor=140d0a" height="44" alt="Download OpenUI.jar"></a>

[**Try it in 2 minutes**](#see-it-in-2-minutes) · [How it works](#how-it-works) · [Spec coverage](#spec-coverage) · [Use it on your server](#use-it-on-your-own-server) · [Themes](#themes) · [For the judges](#for-the-judges)

<img src="docs/img/themes.png" width="880" alt="The same Control Room dashboard on an NPC's wall four times: cyberpunk with neon outlines on dark glass, vanilla with gray beveled Minecraft panels, medieval with parchment on oak, and burn with cream stickers on ember red">

<sub>One OpenUI Lang program, four looks: <b>cyberpunk</b>, <b>vanilla</b>, <b>medieval</b> and <b>burn</b>. The button "Look" on this wall switches between them live.</sub>

</div>

---

## What you get

<table>
<tr>
<td width="33%" valign="top">
<img src="docs/img/demo-oracle.gif" alt="An NPC's wall filling in while a model writes it: cards, stats and buttons type in with a blinking caret">
<h3>A model writes the screen</h3>
Tokens go straight to the wall. Every chunk gives a valid tree, text types in with a caret, and the buttons the model made work.
</td>
<td width="33%" valign="top">
<img src="docs/img/wall-hud-toast.png" alt="The player's view on a sky island with a sidebar showing coins and a quest, and a toast beside it, both in the medieval look">
<h3>UI everywhere in the world</h3>
Boards on walls, a personal menu on <b>F</b>, speech bubbles and name tags over NPCs, a HUD sidebar and toasts. Every player sees and clicks their own copy.
</td>
<td width="33%" valign="top">
<img src="docs/img/theme-vanilla.png" alt="A menu that looks like Minecraft's own: gray beveled panels, sunken slots and stone buttons">
<h3>Your server's look</h3>
A theme is a short YAML file. Five are bundled, from Minecraft's own gray panels to neon glass. A screen or a player can wear a different one.
</td>
</tr>
</table>

- **The whole OpenUI Lang spec.** The parser passes all 59 program cases and all 12 interaction
  cases of the reference conformance suite, plus a streaming property test that cuts every
  program at every character.
- **Vanilla clients only.** Everything is display entities (or maps) and chat. Any vanilla Java
  client that can join the server can use it.
- **Made to be extended.** Components (a `.oui` file or Java), themes, live data tools
  (`Query`/`Mutation`) and your own model behind the AI assistant.

### Four lines are a screen

```
root = Screen("Server", [now, close])
srv = Query("server", {}, {online: 0, max: 0, tps: 20}, 5)
now = Card("Right now", [Stat("Online", srv.online + " / " + srv.max, "player_head", "success"), Progress("TPS", srv.tps, 20, srv.tps >= 18 ? "success" : "warning")], "success")
close = Button("Close", @Close(), "secondary", null, "barrier")
```

Save it as `plugins/OpenUI/screens/server.oui`, run `/oui open server`, and this wall opens in
front of you. It asks the server for fresh numbers every 5 seconds.

<img src="docs/img/example-server.png" width="560" alt="A small wall floating in front of the player: a card 'Right now' with the online count and a green TPS bar, and a Close button">

Want it to look like a Minecraft menu instead? Add one option:
`Screen("Server", [now, close], null, {theme: "vanilla"})`.

Built for the *Burn The Chat* OpenUI Buildathon, Renderer track.

---

## Contents

1. [See it in 2 minutes](#see-it-in-2-minutes)
2. [How it works](#how-it-works)
3. [Spec coverage](#spec-coverage)
4. [Use it on your own server](#use-it-on-your-own-server)
5. [Recipes for server owners](#recipes-for-server-owners)
6. [Reference](#reference): [components](#components), [layout](#layout-model),
   [Screen options](#screen-options), [state and expressions](#state-expressions-and-built-in-functions),
   [Query and Mutation](#query-and-mutation), [actions](#actions), [themes](#themes),
   [custom components](#custom-components), [render backends](#render-backends),
   [AI assistant](#the-ai-assistant-and-your-own-model), [Java API](#java-api),
   [commands](#commands-and-permissions), [configuration](#configuration),
   [troubleshooting](#troubleshooting-and-faq)
7. [Project structure and development](#project-structure-and-development)
8. [For the judges](#for-the-judges)
9. [Credits](#credits)

---

## See it in 2 minutes

Just want the plugin? **[Download OpenUI.jar](https://github.com/fHpro0/openui-minecraft/releases/latest/download/OpenUI.jar)**,
drop it into `plugins/` and start your Paper server: see [Install](#install).
To try everything with one command instead:

You need **JDK 25** (Gradle finds an installed one, or set `OUI_JDK` to its folder) and a vanilla
Minecraft **26.3** client.

```bash
./gradlew runDemo -Poffline        # Windows: gradlew.bat runDemo -Poffline
```

This builds the renderer (`OpenUI.jar`) and the optional demo plugin (`OpenUIDemo.jar`),
downloads Paper 26.3 on the first run and starts it in `demo-server/`. `-Poffline` lets offline
test accounts join and turns the whitelist off, so keep that server private. Running it accepts
the [Minecraft EULA](https://aka.ms/MinecraftEULA). Join `localhost`.

When you arrive, a short tutorial opens: seven steps that show how to look, click and type.
It holds you still while you read (a hit frees you), and `/oui close` closes it. Then you stand
in a hub with a welcome board and three demos, each led by an NPC. Each demo wears its own
theme, to show that the look is the server's choice: the hub is `vanilla`, the Driftlands
`medieval`, the Control Room `cyberpunk` (its **Look** button cycles through all four) and the
Oracle `burn`.

<img src="docs/img/hero.png" width="720" alt="The hub: the welcome board in the vanilla look with three demo tiles, one lit up under the player's aim, and the hub guide Ari with her floating name tag">

| | Demo | What it shows |
|---|---|---|
| <img src="docs/img/demo-driftlands.png" width="320" alt="On the dock of a sky island, the merchant's speech bubble: the player's coins, answer buttons and a grid of item tiles to buy"> | **Driftlands** (Captain Lio, at the east pier, or `/island`) | A game built on OpenUI: your own sky island with a quest chain, NPC speech bubbles, a merchant with a tile shop, an island menu on **F**, a HUD sidebar, toasts and name tags that show your quest state live. |
| <img src="docs/img/demo-control-room.png" width="320" alt="A large wall beside an NPC with tabs Live, Players, News and Poll; the Live tab shows TPS, tick time, memory, a bar chart and a table of worlds"> | **Control Room** (Nova, or `/hub nova`) | Running a server on OpenUI: a live dashboard that refreshes itself, the players online, announcements to everyone (admins only, checked on the server), and a poll on a board where every player votes on their own copy. |
| <img src="docs/img/demo-oracle.gif" width="320" alt="An NPC's wall filling in while a model writes it: after a click on Dashboard, cards, stats and buttons type in with a blinking caret, and the live numbers arrive at the end"> | **The Oracle** (Orin, or `/hub orin`) | Generative UI in the world: pick an idea or type a prompt, and a model writes OpenUI Lang onto the NPC's wall while you watch. The buttons it makes work. |

**Streaming without an API key.** With no key, the Oracle replays answers written in advance
and streams them in token-sized chunks, like a model. The cards say **Replay mode** and every
title ends in "(replay)". You can also replay any screen file as a stream:

```
/oui play status          replays status.oui at 12 characters per tick
/oui play status 3        slower
```

**Streaming with a key.** Put an Anthropic key into `demo-server/plugins/OpenUI/config.yml`
(`anthropic-api-key`), or set `ANTHROPIC_API_KEY` for the server process, and restart. The
Oracle then answers live, and `/oui ask <what you want to see>` builds any screen on your own
wall. Any other model can be plugged in from a plugin ([your own model](#the-ai-assistant-and-your-own-model)).

More about the demo, the hub with or without the optional map, and its commands:
[demo/README.md](demo/README.md).

---

## How it works

### The pipeline

```mermaid
flowchart LR
  src["Model tokens<br/>or a .oui file"] --> parser["Parser.Stream<br/>(lang)"]
  parser --> runtime["Runtime<br/>state, queries, actions"]
  runtime --> session["Session<br/>one program, one player"]
  session --> wall["Wall<br/>placement, cursor, typewriter"]
  wall --> painter["Painter<br/>layout of all components"]
  painter --> surface["Surface"]
  surface --> displays["DisplaySurface<br/>display entities"]
  surface --> maps["PixelSurface<br/>maps in item frames"]
```

- **`lang/`** is a plain Java library with no Minecraft code: lexer, streaming parser,
  evaluator, runtime (state, bindings, queries, mutations, action plans), validation rules,
  incremental editing and a serializer. It is what the conformance tests run against.
- **`Session`** runs one program for one player on one wall. It feeds the parser, runs actions,
  validates forms and hands events to the assistant.
- **`Wall`** decides where the wall hangs (in front of the player, on a block face, over an
  NPC, on the HUD), follows the crosshair and types new text in.
- **`Painter`** lays out the component tree in two columns with pages and records a hit region
  for everything clickable. It draws only through the **`Surface`** interface, so every
  component, built-in or custom, works on both backends.

### Streaming

```mermaid
sequenceDiagram
  participant M as Model
  participant A as Assistant
  participant S as Session (parser + runtime)
  participant W as Wall
  M->>A: chunk
  A->>A: drop prose before the program
  A->>S: push(chunk)
  S->>S: parse new tail, close it implicitly
  S->>W: valid tree (repaint at most every 100 ms)
  W->>W: type new text in, blink the caret
  M->>A: end
  A->>S: end()
  S->>S: final parse, queries start, errors logged
  S->>W: final tree
```

What happens for each chunk:

1. **Prose is dropped.** Models sometimes write "Here's your screen:" first. Lines are skipped
   until one starts a statement, a comment or a code fence. Program text is held back only until
   `name =` shows. Code fences are handled by the parser.
2. **Incremental parse.** `Parser.Stream` parses each finished statement once. The unfinished
   tail is closed implicitly (open strings and brackets) and parsed again on every chunk, so
   every chunk gives a valid, renderable tree. A reference to a statement that has not been
   written yet renders as nothing until it arrives.
3. **Throttled repaint.** While streaming, the wall repaints at most every 100 ms (2 ticks), and
   always on the last chunk.
4. **Typewriter and caret.** New content is revealed in reading order, a few characters per tick
   and faster when it falls behind. A blinking caret marks where the model is writing.
5. **The screen stays in view.** While text streams in, the two columns are not rebalanced and
   display entities snap into place instead of gliding, so nothing lags behind the text. A
   personal or NPC wall starts at reading size and only ever zooms out, in small steps, when
   the screen outgrows the page: the UI stays visible while it grows. When the stream ends and the live data arrives, the
   wall is laid out once more for the final content, which can change the zoom or add a page.
   Boards keep their zoom until the stream ends.
6. **Queries wait for the end.** As the spec requires, `Query` and `Mutation` statements do not
   run while the stream is open. Their defaults show while the screen streams in, and the real
   data replaces them when the stream ends. No tool is called with half-written arguments.
7. **The end.** The whole program is parsed once more and errors go to the console. If the
   answer holds no screen at all (only text, a refusal), the wall shows a small error screen with
   the start of the answer instead of staying empty.

The system prompt asks the model to write `root` first and then the statements in reading order,
so a screen fills in from top to bottom.

<img src="docs/img/streaming.gif" width="560" alt="/oui play status: the Server Dashboard wall fills in card by card, text typing in with a caret; the content zooms out as it grows so the whole screen stays on one page">

### Input

```mermaid
flowchart LR
  look["Look ray from<br/>the player's eyes"] --> hit["Hit region under<br/>the crosshair"]
  hit -->|"Button, Tile, Link"| plan["Validate the form,<br/>run the action plan"]
  hit -->|"Checkbox, Select, Slider"| value["Change the value,<br/>repaint"]
  hit -->|"Input"| focus["Focus: the next chat<br/>message is the value"]
```

- **Pointing.** Every tick the wall intersects the player's look ray with its plane and turns
  the point into wall pixels. The painter recorded a hit region for every clickable element, so
  the element under the crosshair lights up.
- **Clicking.** Left click (arm swing) and right click both press. Invisible click targets in
  front of the wall catch right clicks, so nothing behind it is used by accident. The mouse wheel
  (hotbar scroll) moves a hovered Slider or turns the pages.
- **Typing.** Clicking an Input focuses it. The player presses **T** and types; that chat message
  becomes the value, is checked against the field's rules at once, and is not sent to chat.
- **Per player.** Every wall belongs to one player. Display entities are hidden from everyone
  else, and map frames exist only as packets to that player. State, form values, hover and pages
  live in that player's session, so a board shows each nearby player their own copy and nobody
  sees anyone else's clicks or input.

---

## Spec coverage

The language library in `lang/` is tested against the conformance suite of the OpenUI
specification (`spec/fixtures/1.0` in the [OpenUI repository](https://github.com/thesysdev/openui)).

| Spec area | How it is covered | Tests |
|---|---|---|
| Statements, hoisting, root entry | One statement per line, forward references, comments, code fences, the rules for finding the root | fixtures `grammar` (7), `entry` (7) |
| Expressions | Operators with JavaScript value semantics (coercion, loose equality, `+` on strings), member access, index, pluck, ternaries over several lines | fixtures `evaluation` (9), `RegressionTest` |
| State and bindings | `$state` with defaults, two-way binding on `$binding<T>` props, form scope | fixtures `state` (5), 3 interaction replays |
| Query and Mutation | Defaults first, re-run when their arguments change, refresh interval, `@Run`, mutation status, a missing tool stops the plan | fixtures `actions/006`–`008`, `RegressionTest` |
| Built-in functions | `@Count @Sum @Avg @Min @Max @First @Last @Sort @Filter @Round @Abs @Floor @Ceil @Each`, custom functions | fixtures `evaluation` |
| Actions | `@ToAssistant @OpenUrl @Set @Reset @Run`, `Action([...])` plans, custom actions, events with form state | fixtures `actions` (10), 9 interaction replays |
| Forms and validation | `required email url numeric minLength maxLength min max pattern` | fixture `state/005-validation-rules` |
| Streaming | Valid tree after every chunk; streaming equals parsing; queries wait for the end | fixtures `streaming` (4), `StreamingPropertyTest`, `RegressionTest` |
| Error handling | Error objects with code, statement and path; unknown components and bad arguments dropped; text without statements is a fatal `parse-failed` | fixtures `errors` (12) |
| Incremental editing | Merging a patch into a program by statement name | fixtures `editing` (5) |
| Serialization | A rendered tree written back to OpenUI Lang | fixture `grammar/010-roundtrip-tree` |

**Results of the last run:** 59 of 59 program cases and 12 of 12 interaction cases pass.

**Streaming property test** (`lang/src/test/.../StreamingPropertyTest.java`). Every bundled
screen and component and every demo screen, each also with Windows line endings and wrapped in
prose and a code fence, plus every fixture program and a hand-written edge-case program, is fed
to the streaming parser one character at a time, split in two at every index, and in 20 rounds of
random chunks. After every chunk the result must parse without an exception and evaluate; at the
end it must equal the one-shot parse (tree, errors, statements, unresolved references, state,
queries and mutations).

**Plugin tests** (`plugin/src/test/.../ProgramsTest.java`). Every Oracle answer and the AI
terminal parse with zero errors against the real Minecraft component library, stream to the same
result, and render without runtime errors on sample data, also in the states a player clicks
into. The prose filter in front of the parser is tested on its own.

During development the parser was also compared once against the reference TypeScript
implementation on a larger set of programs. That comparison is not part of this repository.

**Not covered, or different from the spec:**

- `@OpenUrl` and `Link` cannot open a browser from inside Minecraft. They post a clickable link
  in the player's chat, and only for `http` and `https` addresses.
- The assistant does not use incremental editing. Every answer is a complete new program that
  replaces the screen (the prompt asks for that). The merge itself is implemented and tested.
- Parse and runtime errors are logged in the server console. They are not sent back to the model
  for a fix.
- A string literal that contains a raw line break still has its escapes decoded. The reference
  implementation keeps such a string as raw text.

---

## Use it on your own server

### Install

| | |
|---|---|
| Server | **Paper**, built against the 1.21.11 API, developed and tested on **26.3**. `plugin.yml` declares Folia support, and all scheduling goes through the region schedulers. |
| Players | Any vanilla Java client that can join the server. No mod, no resource pack. |
| Java | The server needs Java 21 or newer (whatever your Paper version asks for). |

**[Download OpenUI.jar](https://github.com/fHpro0/openui-minecraft/releases/latest/download/OpenUI.jar)**
(the ready-built plugin from the [latest release](https://github.com/fHpro0/openui-minecraft/releases/latest)).

1. Put `OpenUI.jar` into your server's `plugins/` folder. OpenUI needs no other plugin. The
   demo is optional: add
   [`OpenUIDemo.jar`](https://github.com/fHpro0/openui-minecraft/releases/latest/download/OpenUIDemo.jar)
   next to it if you want the hub and the three demos.
2. Start the server. OpenUI creates `plugins/OpenUI/` with `config.yml` and the bundled
   `screens/`, `themes/` and `components/`.
3. Join. New players get the tutorial once (turn it off with `tutorial.on-join: false`). **F**
   opens the `questlog` screen, and `/oui` opens the `hub` screen.

To build the jar yourself instead you need **JDK 25** (Gradle finds an installed one, or set
`OUI_JDK`); the plugin is Java 21 bytecode:

```bash
./gradlew :plugin:shadowJar        # -> plugin/build/libs/OpenUI.jar
```

On the first start two things are downloaded:

- **The Minecraft client jar** for your server version, once, from Mojang. OpenUI takes the
  Minecraft font, item icons and textures from it and caches it in `plugins/OpenUI/cache/`.
  With `map-screen.download-client-assets: false`, map walls use a system font and no icons.
- **The Anthropic Java SDK**, by Paper's library loader from Maven Central (`libraries` in
  `plugin.yml`). Only the built-in Claude model uses it; the server starts without a key.

### Your first screen

**1. Write a screen file.** Create `plugins/OpenUI/screens/hello.oui`:

```
# My first OpenUI screen. Lines starting with # or // are comments.
root = Screen("Hello", [intro, stats, close])
intro = Text("This wall is **OpenUI Lang**, drawn by the server. Look at a button and click it.")
stats = Card("You", [Stat("Level", me.level, "experience_bottle", "success"), Stat("Biome", me.biome, "grass_block", "info")], "gold")
me = Query("me", {}, {level: 0, biome: "plains"})
close = Button("Close", @Close(), "danger", null, "barrier")
```

The rules come from the OpenUI Lang spec:

- One statement per line: `name = Expression`. The root is `root = Screen(...)`.
- Components take **positional** arguments in signature order. Leave optional ones off the end,
  and write `null` to skip one in the middle (`close` skips the tooltip).
- A statement can use names defined further down (hoisting): `stats` uses `me`.

**2. Open it.** Run `/oui open hello`. The wall opens where you look. Aim with the crosshair
(the hovered element lights up) and click. **F**, the close button, looking away or walking away
closes it.

<img src="docs/img/first-screen.png" width="560" alt="The Hello wall: a line of text, a gold card 'You' with the player's level and biome, and a red Close button">

**3. Edit it live.** Keep the wall open and change `hello.oui`. When you save, the wall repaints
and keeps what the player has already set. Errors go to the console as
`[screen:hello] <code> @<statement>: <message>`.

**4. Make it interactive.**

```
$count = 0
root = Screen("Clicker", [Card("Clicks", [Stat("Count", $count, "emerald", "gold"), Progress("To 10", $count, 10, "info")]), more, reset])
more = Button("Click me", Action([@Set($count, $count + 1), @Sound("entity.experience_orb.pickup")]), "primary")
reset = Button("Reset", @Reset($count), "secondary")
```

**5. Watch it stream.** `/oui play hello` replays the file the way a model would write it.

### Where screens can appear

| Where | Who sees it | How |
|---|---|---|
| **Personal wall** in front of the player | That player | `/oui open <screen>`, a shortcut command (`shortcuts:` in `config.yml`), `openScreen()` |
| **F key** | That player | `hotkey-screen: <screen>`, per world `hotkey-screens.<world>`, `setHotkeyScreen()` |
| **Board** on a wall | Every player within 32 blocks, each with their own copy | Look at a wall: `/oui place <screen> [columns rows] [name]`, `placeBoard()` |
| **NPC** speech bubble or wall | The player who clicked the NPC | `/oui npc <screen> [name] [skin:<player>]`, or look at any entity and run `/oui tag <screen>`, `spawnNpc()` |
| **Name tag** over an NPC | Each player, drawn for them (it can show their quest state) | Automatic (`nametag.oui`); another screen with the tag `oui-tag:<screen>` |
| **HUD** sidebar | That player, fixed to their view | `/oui hud <screen> [player]`, `hud()` |
| **Toast** at the right edge (top centre while a menu or a talk is open) | That player | `@Toast(...)`, `/oui toast <player> <title> \| <text> [\| icon]`, `toast()` |

<table>
<tr>
<td width="33%"><img src="docs/img/wall-board.png" alt="The same poll board seen by two players, one view above the other: the same totals, and each sees their own vote ticked"></td>
<td width="33%"><img src="docs/img/wall-bubble.png" alt="An NPC talking in a speech bubble with numbered answer buttons, its tail pointing at the NPC; another NPC in the background"></td>
<td width="33%"><img src="docs/img/wall-hud-toast.png" alt="The player's view with a sidebar at the top right showing coins and a quest, and a toast beside it"></td>
</tr>
<tr><td>A board: each player votes on their own copy</td><td>An NPC speech bubble</td><td>A HUD sidebar and a toast</td></tr>
</table>

**Personal walls** open where the player looks, at any angle, facing them. They never open inside
a block or behind someone: they come closer and shrink to fit, and move when something comes
between. Opening the menu pauses an NPC talk, and the talk comes back when the menu closes.

**Boards** are saved in `plugins/OpenUI/boards.yml`. `/oui place` hangs one on the block face you
look at, within 24 blocks; `/oui remove [name]` takes one down. `@Close()` on a board goes back to
the board's own screen. A board disappears for a player who goes farther than 40 blocks away.

**NPCs.** `/oui npc <screen> [name] [skin:<player>]` spawns a player-shaped NPC (a mannequin)
where you stand. A skin is a Java player name or one of the default skins every client has:
`skin:default:kai`, `skin:default:noor:slim` (steve, alex, ari, efe, kai, makena, noor, sunny,
zuri). NPCs turn toward nearby players and wave. Any other entity becomes an NPC through
scoreboard tags, including NPCs from other plugins:

| Tag | Meaning |
|---|---|
| `oui:<screen>` | A left or right click opens this screen over the NPC |
| `oui-size:5x3` | Its wall size in maps (default `npc-wall.columns` × `npc-wall.rows`); a screen can also set `width` and `height` |
| `oui-voice:entity.villager.ambient` | The sound it speaks with while its dialog types out |
| `oui-tag:<screen>` | Its name tag screen (default `nametag`) |
| `oui-rank:Captain` | The rank on its name tag |

The vanilla `/tag` command does not accept a `:` in a tag name, so OpenUI has its own: look at
the entity and run `/oui tag <screen> [5x3] [rank]` (`/oui tag off` undoes it). A plugin adds
the tags directly: `entity.addScoreboardTag("oui:shop")`.

**HUD and toasts** need the displays renderer. A HUD panel rides along with the camera and folds
away while a menu, a talk or a nearby board is in front. Each player picks in their settings
how their sidebar shows: **auto** (the default: for about 8 seconds whenever its content changes),
**on** or **off**. **Sneak + F** shows an auto sidebar for a moment, or switches between on and
off. Toasts queue and show one at a time, for as long as the player's setting says (4, 7 or 12
seconds; the default is 7).

---

## Recipes for server owners

Each recipe is a screen file for `plugins/OpenUI/screens/`. Save it, then use the command under it.

### Server rules that new players must accept

```
# plugins/OpenUI/screens/rules.oui
$agree = false
seen = Mutation("oui_tutorial", {state: "done"})
root = Screen("Server rules", [rules, consent, accept], "page", {required: true})
rules = Card("Five rules", [List(["Be kind in chat: no insults, no spam.", "Don't grief or steal. Build your own.", "No cheats, x-ray or duping.", "Keep farms small enough not to lag.", "Help new players find their way."], true)], "gold")
consent = Card("Your turn", [Checkbox("agree", "I have read the rules", $agree), Text($agree ? "Thanks! Now press Accept." : "Tick the box to go on.", $agree ? "success" : "muted")], "info")
accept = $agree ? Button("Accept the rules", Action([@Run(seen), @Close()]), "primary", null, "lime_dye") : Button("Accept the rules", @Sound("entity.villager.no"), "secondary", "Tick the box first", "gray_dye")
```

`required: true` keeps the wall up until its own `@Close()`: looking away, **F**, other menus and
NPCs wait. To show it once to every new player instead of the tutorial, set
`tutorial.screen: rules` in `config.yml`. The `seen` mutation marks it as done for that player,
so it does not come back on the next join (it also shows a "Tutorial done" toast). To show it
by hand: `/oui open rules <player>`.

### A shop NPC

```
# plugins/OpenUI/screens/trader.oui
$pick = ""
npc = Query("npc", {}, {name: "Trader", skin: ""})
buy = Mutation("emerald_buy", {item: $pick})
names = {bread: "Bread", torch: "Torch", iron_pickaxe: "Iron pickaxe"}
root = Screen("Trader", $pick == "" ? [talk, goods] : [talk], "bubble", {width: 5, height: 4})
talk = Dialog(npc.name, $pick == "" ? "Emeralds for goods. Pick something." : names[$pick] + "? Good choice.", $pick == "" ? [Button("Bye!", @Close(), "secondary")] : [Button("Buy it", Action([@Run(buy), @Set($pick, "")]), "primary", null, "emerald"), Button("Back", @Set($pick, ""), "secondary")], npc.skin)
goods = Grid([Tile("Bread", "bread", "1 emerald", @Set($pick, "bread")), Tile("Torch", "torch", "1 emerald", @Set($pick, "torch")), Tile("Iron pickaxe", "iron_pickaxe", "5 emeralds", @Set($pick, "iron_pickaxe"))], 3)
```

Spawn the trader: `/oui npc trader Trader skin:default:efe`. Buying is a `Mutation`, so it needs
a tool on the server. This one takes emeralds from the player's inventory, in your plugin's
`onEnable` (see [Java API](#java-api)):

```java
OpenUIPlugin oui = (OpenUIPlugin) getServer().getPluginManager().getPlugin("OpenUI");
Map<String, Integer> prices = Map.of("bread", 1, "torch", 1, "iron_pickaxe", 5);
oui.registerTool("emerald_buy", "Mutation. {item: string} buys one item for emeralds", (player, args) -> {
    String item = String.valueOf(args.get("item"));
    Integer price = prices.get(item);
    Material material = Material.matchMaterial(item);
    if (price == null || material == null) return Map.of("ok", false);
    if (!player.getInventory().containsAtLeast(new ItemStack(Material.EMERALD), price)) {
        oui.toast(player, "Not enough emeralds", "That costs " + price, "emerald");
        return Map.of("ok", false);
    }
    player.getInventory().removeItem(new ItemStack(Material.EMERALD, price));
    player.getInventory().addItem(new ItemStack(material));
    oui.toast(player, "Thank you", "Enjoy your " + item, item);
    return Map.of("ok", true);
});
```

No Java at hand? Point the buttons at your shop plugin's commands instead:
`@RunCommand("...")` runs a command as the player, with the player's own permissions.

### A live status board

```
# plugins/OpenUI/screens/serverboard.oui
srv = Query("server", {}, {tps: 20, online: 0, max: 0, uptimeMinutes: 0}, 5)
list = Query("players", {}, {players: []}, 10)
root = Screen("Server", [now, who])
now = Card("Right now", [Stat("Online", srv.online + " / " + srv.max, "player_head", "success"), Stat("TPS", srv.tps, "clock", srv.tps >= 18 ? "success" : "warning"), Stat("Uptime", srv.uptimeMinutes + " min", "clock", "gold")], "success")
who = Table([Col("Player", list.players.name), Col("World", list.players.world), Col("Ping", list.players.ping)])
```

Look at a wall and run `/oui place serverboard 4 3`. The fourth argument of `Query` refreshes
it every 5 and 10 seconds, for every player in front of the board. The bundled `status.oui` is a
bigger dashboard with day and weather buttons for admins.

### A HUD sidebar

```
# plugins/OpenUI/screens/sidebar.oui
me = Query("me", {}, {level: 0, health: 20, food: 20}, 2)
srv = Query("server", {}, {online: 0}, 10)
root = Screen("My stats", [Stat("Level", me.level, "experience_bottle", "success"), Stat("Health", me.health, "golden_apple", "danger"), Stat("Food", me.food, "cooked_beef", "gold"), Stat("Online", srv.online, "player_head", "info")], "hud", {anchor: "top-right", width: 2, height: 3})
```

Show it: `/oui hud sidebar <player>`; take it down: `/oui hud off <player>`. From a plugin,
`oui.hud(player, "sidebar")` on join. To show sidebars all the time by default, set
`player-defaults.sidebar: on`.

### An announcement toast

To one player: `/oui toast Steve Event tonight | The arena opens at 8 pm | bell`.
From a button in any screen, to the player who clicks:

```
remind = Button("Remind me", @Toast("Event tonight", "The arena opens at 8 pm", "bell"), "primary", null, "bell")
```

To everyone, from a plugin:

```java
for (Player p : Bukkit.getOnlinePlayers()) oui.toast(p, "Event tonight", "The arena opens at 8 pm", "bell");
```

A toast can also be a whole OpenUI program with its own duration:
`oui.toastProgram(p, "root = Screen(\"Double XP\", [Text(\":experience_bottle: Every quest pays twice\")], \"hud\", {anchor: \"bottom-right\", width: 2, height: 1, duration: 10})")`.
The demo's Control Room has a complete announcement form for admins.

### An AI helper NPC

```
# plugins/OpenUI/screens/helper.oui
root = Screen("Ask the helper", [ask, ideas], null, {assistant: true, width: 5, height: 3})
ask = Form("question", [Input("q", "What should I build for you?", null, {required: true, minLength: 4}, false, "a shop for enchanted books"), Button("Build it", @ToAssistant("Build this UI"), "primary", null, "blaze_powder")])
ideas = Grid([Tile("Who is online", "player_head", "Live data", @ToAssistant("A dashboard of who is online, with their health and ping")), Tile("Mob quiz", "zombie_head", "3 questions", @ToAssistant("A quiz about Minecraft mobs with 3 questions"))], 2)
```

Spawn it: `/oui npc helper Helper skin:default:sunny`. With `assistant: true` the screen's
`@ToAssistant` clicks go to the model, together with the typed values, and the answer streams onto
the NPC's wall. A **back** button in the answer's header returns to this screen. It needs a model:
an `anthropic-api-key`, or a plugin that sets one. The model knows the components, Minecraft
item ids and the [tools](#query-and-mutation) of your server; it does not know your server's
rules unless a tool or the screen tells it.

---

## Reference

### Components

27 built-in components. `?` marks an optional argument, and `$binding<T>` means the argument can
be a `$state` variable for two-way binding. `tone` is one of `"body"`, `"heading"`, `"muted"`,
`"success"`, `"warning"`, `"danger"`, `"info"`, `"gold"`. After a start, the complete
machine-readable spec is in `plugins/OpenUI/library.json`, and the prompt the model gets is in
`plugins/OpenUI/system-prompt.txt`.

<details>
<summary><b>All 27 components with their signatures</b></summary>

| Group | Component | Signature and notes |
|---|---|---|
| Root | **Screen** | `Screen(title, children, style?, options?)`. style: `"page"` (default), `"modal"` (compact window), `"bubble"` (NPC speech bubble, no window), `"tag"` (name tag over an NPC), `"hud"` (HUD panel or toast). options: see [Screen options](#screen-options) |
| Layout | **Card** | `Card(title, children, tone?)`. Nest cards for sub-sections; `gold`, `danger`, `info`, `muted` tint the card |
| | **Stack** | `Stack(children)`: groups children without a title |
| | **Divider** | `Divider()` |
| Text | **Text** | `Text(text, tone?)`. Supports `**bold**`, `*italic*` and inline item icons such as `:diamond:` |
| | **List** | `List(items, ordered?)` |
| | **Link** | `Link(text, url)`. A click posts a clickable link in chat (`http` and `https` only) |
| Walkthrough | **Step** | `Step(title, text, icon?, step?, total?, task?, tone?, choices?)`: progress dots, a big icon and title, the text in big letters, what to try now, and its Buttons in a row. Spans the wall |
| Minecraft | **Item** | `Item(item, label, description?, count?)`: a real item icon; count 1–99 |
| | **Head** | `Head(player, label?)`: a player's face |
| Data | **Stat** | `Stat(label, value, icon?, tone?)` |
| | **Progress** | `Progress(label, value, max?, tone?)`; max defaults to 100 |
| | **BarChart** | `BarChart(bars, unit?)`; bars scale to the largest value |
| | **Bar** | `Bar(label, value, tone?)` |
| | **Table** | `Table(columns)`; spans both columns. Keep it under 5 columns and 12 rows |
| | **Col** | `Col(label, data)` |
| Forms | **Form** | `Form(name, children)`: the field values travel with its buttons' actions |
| | **Input** | `Input(name, label, value?: $binding<string>, rules?, multiline?, placeholder?)`. Click it, press **T**, type in chat |
| | **Checkbox** | `Checkbox(name, label, value?: $binding<boolean>)` |
| | **Slider** | `Slider(name, label, min, max, step?, value?: $binding<number>)`. The mouse wheel moves a hovered slider |
| | **Select** | `Select(name, label, options, value?: $binding<string>)`. Options show as chips |
| | **Option** | `Option(value, label, icon?)`. The icon is drawn on the chip |
| Actions | **Button** | `Button(label, action?, variant?, tooltip?, icon?)`. variant: `"primary"`, `"secondary"`, `"danger"`. **A Button without an action sends its label to the assistant** |
| | **Grid** | `Grid(children, columns?)`: big tiles in rows, up to 4 columns by default. At the top level it spans the wall |
| | **Tile** | `Tile(label, icon?, caption?, action?, variant?, tooltip?)`. **A Tile without an action is a picture, not clickable** |
| NPCs | **Dialog** | `Dialog(speaker, text, choices?, face?)`: the NPC's face and name, text that types itself out, numbered answer Buttons. In a `"bubble"` screen it is a speech bubble beside the NPC |
| | **Nameplate** | `Nameplate(name, role?, rank?, badge?, icon?, tone?)`: a name tag. badge `"!"` (has a quest for you), `"?"` (a reward waits) or any short text |

Item ids are vanilla ids such as `diamond_sword`, `oak_log` or `golden_apple`. An element that
fails to draw shows as a red `[Name]` marker instead of blanking the wall.

</details>

<details>
<summary><b>Examples: text, items, data, forms, tiles, dialogs, name tags</b></summary>

```
intro = Text("This window is **OpenUI Lang**. Look at something and click it.")
features = Card("What it can do", [List(["Live server data with **Query**", "Inputs, toggles, sliders and selects"]), Divider(), Text("Nest Cards for sub-sections.", "muted")], "gold")
gear = Card("Gear", [Item("elytra", "Elytra", "Fly away. **300** coins"), Item("ender_pearl", "Ender Pearl", "**6** coins each", 16)], "gold")
welcome = Card("Welcome", [Head(me.name, "Welcome back, " + me.name + "!"), Stat("Health", me.health + " / 20", "golden_apple", "danger")])
tps = Progress("Server load (TPS)", srv.tps, 20, srv.tps >= 18 ? "success" : "warning")
health = BarChart(@Each(list.players, "p", Bar(p.name, p.health, "danger")), "hp")
table = Table([Col("Player", list.players.name), Col("Level", list.players.level)])
```

`list.players.name` *plucks* the field `name` from every element of the array.

```
form = Form("profile", [Input("nick", "Nickname", null, {required: true, minLength: 3, maxLength: 16}), Input("bio", "About you", null, {maxLength: 200}, true), Checkbox("pvp", "Allow PvP"), Slider("render", "Render distance", 2, 32, 1), Select("lang", "Language", [Option("en", "English"), Option("de", "Deutsch")]), save])
save = Button("Save", @ToAssistant("Save my profile"), "primary")
```

<img src="docs/img/form-validation.png" width="560" alt="The bundled Profile settings form after Save was clicked with a nickname and a wrong e-mail: a red message under the e-mail field">

```
$detail = ""
goods = Grid([Tile("Oak sapling", "oak_sapling", "5 coins", @Set($detail, "oak_sapling"), "primary"), Tile("Bone meal", "bone_meal", "8 coins", @Set($detail, "bone_meal"), "secondary")], 2)
```

```
$page = 0
npc = Query("npc", {}, {name: "Guide", skin: ""})
root = Screen("Guide", [talk], "bubble")
talk = Dialog(npc.name, "Welcome! Look at an answer and click it.", [Button("Tell me more", @Set($page, 1), "primary"), Button("Bye!", @Close(), "secondary")], npc.skin)
```

```
# nametag.oui, the default name tag over every NPC
npc = Query("npc", {}, {name: "", role: "", rank: "", icon: ""})
root = Screen("", [Nameplate(npc.name, npc.role, npc.rank, "", npc.icon)], "tag")
```

</details>

### Layout model

A page wall has two columns. Cards and loose content flow down the left column, then the right,
and turn into pages with arrow buttons when they overflow. Content that fits on one page is
balanced over both columns. **Top-level Buttons form the bottom bar.** Wide content (a `Table`,
a top-level `Grid`, `Dialog` or `Step`) spans both columns. Very narrow walls, like a sidebar,
use one column. Loose elements outside a card sit on an untitled card, so text never lands on the
background. Every personal menu has a gear button in its header that opens the player's
settings (`player-settings`), and an answer of the assistant has a back button.

Personal walls and speech bubbles zoom so that text has the size the server (`text-size`) and
the player (Text size setting) want; bigger text means more pages, not a bigger wall. Boards pick
the largest zoom (up to `max-zoom`) that fits their content on one page.

### Screen options

`Screen(title, children, style, {…})` accepts these options, all optional. Write `null` for the
style to keep the default: `Screen("Shop", [...], null, {width: 5, height: 4})`.

<details>
<summary><b>All Screen options</b></summary>

| Option | Applies to | Meaning |
|---|---|---|
| `width`, `height` | Personal walls, NPC walls, HUD | Size in maps (one map is 128 px). Personal walls and HUD 1–16 × 1–10, NPC walls 1–8 × 1–6. Boards keep the size they were placed with |
| `zoom` | Boards | Board pixels per block, 1–2. By default the largest zoom that fits one page |
| `scale` | Personal walls, NPC walls, HUD | Blocks per map: personal 0.25–3 (default `map-screen.scale`), NPC 0.3–1.5, HUD 0.02–0.4 (default 0.13) |
| `distance` | Personal walls, NPC bubbles | Blocks from the player's eyes: personal 0.8–32, NPC 1.5–8 (default `npc-wall.distance`) |
| `closeDistance` | Personal walls, NPC walls | How far the player may walk away before it closes |
| `hideAngle` | Personal walls | Degrees the player may look away before it closes (or, with `follow`, comes back): default 60, or 45 with `follow`; 30–180 |
| `anchor` | HUD | `right`, `left`, `top`, `bottom`, `top-right`, `bottom-right`, `top-left`, `bottom-left` or `center`. A player who put their sidebar on the left gets `left` for `right` |
| `duration` | HUD | Seconds until the panel closes by itself. A toast program without it stays 4 seconds |
| `follow` | Personal walls | `true`: when the player looks or walks away, the wall comes back in front of them instead of closing |
| `required` | Personal walls | `true`: the player has to finish it (a tutorial, rules). Looking or walking away, **F**, the close button, other menus and NPCs don't take it down; only its own `@Close()` (or `@Open`) does, and `/oui close`, a world change or leaving the server. Implies `follow`, and hides the close and gear buttons |
| `lock` | Personal walls | `true`: while the wall is up and nothing blocks the view, the player can't walk or jump and their view stays on the wall. A hit frees them |
| `theme` | Any wall | The look of this wall, by the name of a theme file (`"vanilla"`, `"cyberpunk"`, …). Without it the wall uses the player's theme, else the server's. See [Themes](#themes) |
| `assistant` | Any wall | `true`: a prompt screen like the bundled `terminal`. Its `@ToAssistant` clicks and Buttons without an action go to the AI assistant, and the answer streams onto the same wall |

</details>

### State, expressions and built-in functions

```
$coins = 500
$item = "diamond_sword"
order = Select("item", "Item", [Option("diamond_sword", "Diamond Sword", "diamond_sword"), Option("elytra", "Elytra", "elytra")], $item)
prices = {diamond_sword: 40, elytra: 300}
total = $amount * prices[$item]
```

- `$name = default` declares state. Passed to a binding argument (such as `value`), `$item` is
  two-way: picking an option writes `$item`. Everywhere else it reads the value. State belongs to
  one player on one wall and survives hot reloads.
- Operators: `+ - * / %`, `== != > < >= <=`, `&& || !`, the ternary `cond ? a : b`, member
  access `a.b`, index `a[0]` and pluck `rows.name`. Values follow JavaScript rules.
- Built-in functions: `@Count`, `@Sum`, `@Avg`, `@Min`, `@Max`, `@First`, `@Last`,
  `@Sort(list, field?, "asc"|"desc")`, `@Filter(list, field, op, value)` (op: `==`, `!=`, `>`,
  `<`, `>=`, `<=`, `contains`), `@Round(n, digits?)`, `@Abs`, `@Floor`, `@Ceil` and
  `@Each(list, "item", template)`.

### Query and Mutation

```
srv = Query("server", {}, {version: "…", tps: 20, online: 0, max: 0}, 5)
setDay = Mutation("setTime", {time: "day"})
day = Button("Make it day", Action([@Run(setDay), @Run(w)]), "primary", "Admins only", "sunflower")
```

- `Query("tool", {args}, {defaults}, seconds?)` reads data. The defaults render at once; the
  query runs when the program is complete (after a stream ends), runs again when its arguments
  change, and every `seconds` if given.
- `Mutation("tool", {args})` changes something and runs only through `@Run(name)`.
  `@Run(queryName)` fetches a query again.
- Tools run on the viewing player's thread (the main thread on Paper). A tool that fails stops
  the rest of the action plan and logs the error.

<details>
<summary><b>Built-in tools</b></summary>

| Tool | Kind | Arguments and result |
|---|---|---|
| `players` | Query | `{count, max, players: [{name, health, level, world, ping, gamemode}]}` |
| `server` | Query | `{version, tps, online, max, motd, uptimeMinutes}` |
| `world` | Query | `{name, time, day, isDay, weather, difficulty, players}` of the viewer's world |
| `me` | Query | `{name, health, maxHealth, food, level, xp, gamemode, world, x, y, z, biome}` |
| `inventory` | Query | `{items: [{item, count}]}` of the viewer |
| `npc` | Query | `{name, role, rank, icon, skin, screen}` of the NPC the wall belongs to |
| `setTime` | Mutation, needs `openui.admin` | `{time: "day" \| "noon" \| "night" \| "midnight" \| number}` |
| `setWeather` | Mutation, needs `openui.admin` | `{weather: "clear" \| "rain" \| "thunder"}` |
| `give` | Mutation, needs `openui.admin` | `{item, count?}` gives the viewer an item |
| `teleport` | Mutation, needs `openui.teleport` | `{player}` teleports the viewer to that player |

The settings and tutorial screens use four more tools, kept out of the model's prompt:
`oui_prefs` (the player's settings and a setup check), `oui_pref` (`{key, value}`, `"next"` cycles),
`oui_test` (`{what: "toast" | "sidebar" | "sound"}`) and `oui_tutorial` (`{state}`).

Plugins add tools with [`registerTool`](#java-api). A tool registered with a description is
listed in the model's prompt, so the model can use its data. A plugin tool with a built-in's name
replaces it.

</details>

### Actions

| Action | What it does |
|---|---|
| `@Set($var, value)`, `@Reset($var, …)` | Change state |
| `@Run(queryOrMutation)` | Run a mutation, or fetch a query again |
| `@ToAssistant("message", context?)` | Send the message and the form values to the assistant |
| `@OpenUrl(url)` | Post a clickable link in chat (`http` and `https` only) |
| `@RunCommand("spawn")` | Run a command **as the player, with the player's own permissions** |
| `@Open("screen")` | Show another screen file in place of this one, on the same wall |
| `@Close()` | Close the wall. On a board, go back to the board's own screen |
| `@Sound("entity.player.levelup")` | Play a sound to the player |
| `@Toast(title, text?, icon?)` | Show a toast to the player |
| `Action([a, b, …])` | Run several actions in order |

- **Form validation.** When a button's action contains `@ToAssistant`, `@Run` or a Minecraft
  action (`@RunCommand`, `@Open`, `@Sound`, `@Toast`), the fields of its form are checked first,
  and the action runs only if they all pass. Errors appear under the fields. `@Set`, `@Reset`,
  `@OpenUrl` and `@Close` alone skip the check, so a Cancel button works with empty fields. A
  field is also checked as soon as the player types into it.
- **Validation rules:** `required`, `email`, `url`, `numeric`, `minLength`, `maxLength`, `min`,
  `max` and `pattern`. A `pattern` that takes longer than 50 ms to match counts as not matching,
  so a regular expression written by a model cannot hold up the server.
- **Buttons without an action** send their label to the assistant, like `@ToAssistant(label)`.
  The assistant takes these clicks on screens with `assistant: true`, on the `terminal` screen and
  on its own answers. On other walls the message is echoed to the player in chat and logged.
- **Opening screens on a board or NPC wall.** `@Open("other")`, `@RunCommand("oui open other")`
  or a configured shortcut opens the other screen on that same wall, for that player only.

### Themes

A theme is a YAML file in `plugins/OpenUI/themes/`. It changes how every component is drawn, and
no screen has to change. Five are bundled:

| `burn` (default) | `cyberpunk` | `vanilla` |
|---|---|---|
| <img src="docs/img/theme-burn.png" width="270" alt="The hub screen in the burn theme: yellow, blue and cream cards with ink outlines and hard shadows on a red ember panel, and a ticker along the bottom"> | <img src="docs/img/theme-cyberpunk.png" width="270" alt="The same screen in the cyberpunk theme: square dark panels with cyan outlines and a magenta offset, yellow title and ticker, a faint grid on dark glass"> | <img src="docs/img/theme-vanilla.png" width="270" alt="The same screen in the vanilla theme: gray beveled inventory panels on a dimmed world, sunken slots, green and stone buttons"> |
| Burn The Chat style: cream paper cards, ink outlines, hard shadows, an ember background, a ticker and real fire | For a sci-fi or cyberpunk server: square panels on dark glass, cyan outlines with a magenta offset, warning-tape yellow | Minecraft's own menus: gray inventory panels with beveled edges, sunken slots, stone buttons, no ticker |

| `medieval` | `blueprint` |
|---|---|
| <img src="docs/img/theme-medieval.png" width="270" alt="The same screen in the medieval theme: parchment cards on dark oak with a lantern, wax-red buttons and lettering in normal case"> | <img src="docs/img/theme-blueprint.png" width="270" alt="The same screen in the blueprint theme: translucent blue glass with a grid, thin light outlines and brass accents"> |
| For a role-play server: parchment on oak boards, wax-red seals for buttons, gold leaf, a lantern | Translucent glass with a grid and thin light outlines; the world shows through (displays renderer) |

A wall takes its theme from the first of these that is set:

1. **The screen**: `Screen("Shop", [...], null, {theme: "medieval"})`. The option is an
   expression like any other, so `{theme: $look}` lets a button restyle the wall while it is
   open. The demo's Control Room does that.
2. **The player**: `oui.setTheme(player, "medieval")` from a plugin. Everything that player sees
   then uses it (menus, NPC walls, boards, the HUD, toasts) until they leave or you pass `null`.
   The demo uses it for the whole Driftlands world.
3. **The server**: `/oui theme <name>` switches live and saves it to `map-screen.theme`.

Saving a theme file reloads it at once on every open wall. The model behind the AI assistant
knows the option too: asked for "a cyberpunk shop", it can pick the theme itself.

**Your own theme:** copy a file, rename it and keep only the keys you change. Section names don't
matter, only key names do. A color is `#rrggbb`, `#aarrggbb` (translucent) or the name of
another token:

```yaml
# plugins/OpenUI/themes/midnight.yml
palette:
  paper: "#e8ecf5"
  gold: "#8fb3ff"
roles:
  background: "#101828"
  backgroundTop: "#05080f"
  card: paper
  primary: gold
shape:
  radius: 10
  upperCase: false
motifs:
  ticker: "✦ {title} ✦"
  flames: ""            # no fire
  burn: false           # no burn animation on open and close
```

<details>
<summary><b>All theme tokens</b></summary>

| Group | Tokens |
|---|---|
| Palette | `ink`, `ink2`, `paper`, `paper2`, `flame`, `ember`, `gold`, `hot`, `blue`, `green`, `smoke`, `ash` |
| Surfaces | `background`, `backgroundTop`, `backgroundDots`, `outline`, `shadowColor`, `card`, `cardText`, `tile`, `muted`, `field`, `fieldText` |
| Tones | `heading`, `success`, `warning`, `danger`, `info`, `goldText`, `link`; on dark cards `onDark`, `mutedOnDark`, `successOnDark`, `warningOnDark`, `dangerOnDark`, `infoOnDark`, `goldOnDark`, `linkOnDark` |
| Tinted cards | `goldCard`, `dangerCard`, `infoCard`, `mutedCard` |
| Buttons | `primary`, `primaryText`, `secondary`, `secondaryText`, `dangerButton`, `dangerText`, `hover`, `accent`, `selected`, `selectedText`, `focus` |
| Title, ticker, tooltip | `title`, `titleOutline`, `titleShadow`, `tickerBackground`, `tickerText`, `tooltip`, `tooltipText` |
| Background | `fadeFrom`, `fadeTo`, `dots`, `grid`, `gridColor` |
| Shape | `radius`, `maxRadius` (no box is rounder than this; 0 gives a square look), `bevel` (pixels of highlight and shade inside every box, like a vanilla panel; with `bevelLight`, `bevelDark`), `stroke`, `shadow`, `wallRadius`, `wallStroke`, `wallShadow`, `titleScale`, `titleExtrude`, `headingScale`, `upperCase` |
| Motifs | `ticker` (`{title}` is replaced, `""` turns it off), `titleIcon`, `flames`, `flamesSize`, `burn` |

The source of truth for names and defaults is `plugin/src/main/java/dev/oui/paper/Theme.java`.
With the displays renderer, every text color is pushed toward black or white where needed until
it contrasts with what is really behind it, also in custom themes.

</details>

### Custom components

**As a template file (no code).** Put `plugins/OpenUI/components/<Name>.oui` on the server. The
file name is the component name and starts with a capital letter. This is the bundled
`QuestCard.oui`:

```
# A quest with its reward and progress; tone "gold" while active, "muted" when done.
$title = "A new quest"
$reward = "diamond"
$value = 0
$max = 3
$tone = "gold"
root = Card($title, [Item($reward, "Reward", $value >= $max ? "Claimed" : "Finish the quest to claim it"), Progress($value >= $max ? "Done" : "Progress", $value, $max, $value >= $max ? "success" : "info")], $value >= $max ? "muted" : $tone)
```

- The `#` comment lines become the description, which the model reads.
- Each `$variable = default` is a prop, in that order; its type comes from the default.
- `root` is what the component draws. A template whose root is a `Card` counts as a card.
- Use it like a built-in: `QuestCard("Slay the dragon", "elytra", 2, 5)`. The bundled
  `questlog.oui` uses `QuestCard` and `Banner`.
- A template with a built-in's name replaces that built-in; inside the template, the name still
  means the original. Saving a file reloads it; `/oui components` reloads all and lists them.
- New components are added to `library.json` and the system prompt, so the model uses them.

**In Java.** [`registerComponent`](#java-api) with a renderer that draws through `Painter.Ctx`,
so it works on both backends.

### Render backends

Set `renderer:` in `config.yml`, or switch live with `/oui renderer displays|maps`. Open walls
close and use the new backend the next time they open.

| | `displays` (default) | `maps` |
|---|---|---|
| Made of | Text, item and block display entities, shown only to that player | Maps in invisible item frames, sent only to that player |
| Colors | Exact, with alpha (glass themes) | About 240 map colors, dithered |
| Text | Crisp client font, contrast checked against what is behind it | Rasterized pixels |
| Items | 3D items, animated blocks, real fire | Flat icons |
| Motion | Smooth interpolation, fold-out and burn animations | Animated frames |
| HUD, toasts, name tags | Yes | No HUD; a toast shows in the action bar; NPCs keep plain names |

### The AI assistant and your own model

The assistant behind `/oui ask`, the `terminal` screen and every `assistant: true` screen sends
the player's request to a model with a system prompt built from the component library, the actions
and the tools, and streams the answer onto the wall.

- **Conversation per wall.** Every wall keeps its own conversation; the first request and the
  last ten exchanges are sent along. A click on an answer (a Button without an action, or
  `@ToAssistant`) becomes the next user turn: "User clicked: …" with the form values and state.
  The answer replaces the screen.
- **Back.** An answer that was asked from a screen (the terminal, an NPC's prompt screen) has a
  back button in its header that returns to that screen.
- **Errors.** A model error shows "Assistant unavailable" with the message on the wall. An answer
  without a program shows "No screen in this answer" and the start of what the model wrote.
- **Cancelling.** When the wall closes or moves on, or the player leaves, the model is told to
  stop (`Reply.cancelled()`), and the built-in Claude model closes its request.

**Claude (built in).** Set `anthropic-api-key` in `config.yml`, or leave it empty and set
`ANTHROPIC_API_KEY` for the server process. `model`, `effort` (`low` streams fastest) and
`max-tokens` are in the config. Without a key and without a model from a plugin, `/oui ask` and
the terminal say that the assistant is not configured.

**Your own model.** Any plugin can answer instead: another provider, a local model or a scripted
one. Implement `dev.oui.paper.Model` and call `setModel` (`myLlm` stands for your client):

```java
oui.setModel((player, conversation, systemPrompt, reply) -> Thread.ofVirtual().start(() -> {
    try {
        for (String chunk : myLlm.stream(systemPrompt, conversation)) {
            if (reply.cancelled()) return;   // the wall closed or moved on, or the player left
            reply.push(chunk);
        }
        reply.end();
    } catch (Exception e) {
        reply.fail(e.getMessage());          // shown on the wall
    }
}));
```

- `conversation` is a list of `Model.Turn(boolean user, String text)`, oldest first; the last one
  is the player's request or click. `systemPrompt` is the prompt Claude gets.
- `respond` is called on the player's thread and must not block it. `push`, `end` and `fail` may
  be called from any thread; OpenUI moves the work to the player's thread and keeps the order.
- OpenUI keeps the conversation, drops prose before the program and shows the error screen.
- `setModel(null)` puts Claude back. The demo's Oracle uses this for its replay model.

### Java API

OpenUI is an ordinary Paper plugin. Add `depend: [OpenUI]` to your `plugin.yml`, compile against
`OpenUI.jar` as `compileOnly` (inside this build the demo uses `compileOnly(project(":plugin"))`),
and get the instance:

```java
OpenUIPlugin oui = (OpenUIPlugin) getServer().getPluginManager().getPlugin("OpenUI");
```

<details>
<summary><b>All public methods of <code>dev.oui.paper.OpenUIPlugin</code></b></summary>

| Method | Purpose |
|---|---|
| `registerTool(String name, BiFunction<Player, Map<String,Object>, Object> tool)` | Adds a tool for `Query("name", …)` and `Mutation("name", …)`. It gets the viewer and the args (numbers as `Double`) and returns plain values (`Map`, `List`, `String`, `Double`, `Boolean`) |
| `registerTool(String name, String description, BiFunction<…> tool)` | The same, with a line for the model, e.g. `"Query. {} → {balance: number}"` |
| `openScreen(Player p, String screen)` | Opens a screen file on the player's personal wall |
| `refresh(Player p)` | Runs every query on that player's walls again, after their data changed |
| `installScreen(String name, InputStream in, boolean overwrite)` | Copies a screen file into `plugins/OpenUI/screens` (throws `IOException`) |
| `setHotkeyScreen(String world, String screen)` | What **F** opens in a world (`null` resets it) |
| `hud(Player p, String screen)` / `toggleHud(Player p)` | Shows a HUD panel (`null` takes it down) / the same as Sneak + F |
| `toast(Player p, String title, String text, String icon)` | Shows a toast for as long as the player's setting says |
| `toastProgram(Player p, String program)` | Shows a toast written in OpenUI Lang (a `"hud"` Screen; `duration` defaults to 4 s) |
| `placeBoard(String name, String screen, Location block, BlockFace face, int cols, int rows)` / `hasBoard(String name)` | Hangs a board on a block face, saved in `boards.yml` |
| `spawnNpc(Location at, String screen, String name, String skin, String role, String icon)` | Spawns a player-shaped NPC that opens `screen` |
| `openNpc(Player p, Entity npc, String screen)` | Opens an NPC's screen for a player |
| `registerComponent(String name, String description, List<Components.Prop> props, boolean card, Components.Renderer renderer)` / `unregisterComponent(String name)` | Adds, replaces or removes a component. The model learns it at once, and open walls repaint |
| `setTheme(Player p, String theme)` / `themes()` | The look of everything that player sees until they leave (`null`: the server's theme again) / the names of the theme files |
| `setModel(Model model)` | Sets the model behind the assistant; `null` puts Claude back |
| `hasModel()` / `modelName()` | Whether the assistant can answer / the name of the model that answers, or `null` |
| `ask(Player p, String prompt)` | The same as `/oui ask` for that player; `false` if no model can answer |

</details>

**A live data tool:**

```java
oui.registerTool("coins", "Query. {} → {balance: number}", (player, args) -> Map.of("balance", (double) economy.balance(player)));
try (InputStream in = getResource("screens/wallet.oui")) {
    oui.installScreen("wallet", in, false);
} catch (IOException e) {
    getLogger().warning("could not install wallet.oui: " + e);
}
// later, when the balance changes:
oui.refresh(player);
```

```
w = Query("coins", {}, {balance: 0})
root = Screen("Wallet", [Stat("Coins", w.balance, "emerald", "gold")])
```

**A component in Java:**

```java
oui.registerComponent("Coins", "The player's coin balance",
    List.of(new Components.Prop("amount", "number", true)), false,
    (el, ctx) -> ctx.block(20, 4, (x, y, w, chars) ->
        ctx.surface().text("⛃ " + el.props.get("amount"), x, y, ctx.tone("gold"), 2, true, false)));
```

Prop types are `"string"`, `"number"`, `"boolean"`, `"array"` and `"any"`. `Painter.Ctx` offers
`width()`, `theme()`, `surface()`, `ink()`, `dark()`, `tone(name)`, `block(height, cost, paint)`,
`render(element)`, `children(elements)`, `card(title, tone, elements)`, `key()`, `hovered(key)`,
`hit(x, y, w, h, action, label, tooltip, key)`, `button(label, variant, action, x, y, w)`,
`box(x, y, w, h, fill)`, `paragraph(text, x, y, w, color)` and `lines(text, w)`. `Surface` has the
drawing primitives `rect`, `frame`, `text`, `item`, `head`, `glyph`, `block`, `gradient`,
`ticker`, `flames` and `width`.

### Commands and permissions

| Permission | Default | Grants |
|---|---|---|
| `openui.use` | everyone | `/oui` and its player subcommands, for oneself |
| `openui.admin` | op | Boards, NPCs, themes, renderer, components, toasts, test hooks, and any subcommand for another player; the `setTime`, `setWeather` and `give` tools |
| `openui.teleport` | op | The `teleport` tool in screens |

<details>
<summary><b>All commands</b></summary>

| Command | Permission | What it does |
|---|---|---|
| `/oui` | use | Same as `/oui open hub` |
| `/oui open [screen] [player]` | use | Opens a screen on a personal wall |
| `/oui play [screen] [player] [chars-per-tick]` | use | Opens a screen as a simulated stream (12 characters per tick by default). `/oui play status 4` sets the speed without a player |
| `/oui ask <prompt>` | use | The assistant builds a UI on your wall. From the console: `/oui ask <player> <prompt>` |
| `/oui list` | use | Lists the screen files |
| `/oui close [player]` | use | Closes the personal wall and an NPC talk, also a `required` screen |
| `/oui settings [player]` | use | Opens the player's settings (`player-settings`) |
| `/oui tutorial [player] [reset]` | use | Opens the tutorial; `reset` also shows it again on the next join |
| `/oui hud <screen\|off\|toggle> [player]` | use | Shows, removes or toggles a HUD panel |
| `/oui boards` | use | Lists the boards |
| `/oui place <screen> [columns rows] [name]` | admin | Hangs a board on the wall you look at (2–8 × 2–6, default 5 × 3) |
| `/oui remove [name]` | admin | Removes a board (without a name: the nearest within 16 blocks) |
| `/oui npc <screen> [name] [skin:<player>]` | admin | Spawns an NPC that opens the screen |
| `/oui tag <screen\|off> [5x3] [rank]` | admin | Makes the entity you look at (within 8 blocks) an NPC for that screen, with an optional wall size and rank |
| `/oui theme [name]` | admin | Shows or switches the theme |
| `/oui renderer [displays\|maps]` | admin | Shows or switches the backend |
| `/oui components` | admin | Reloads and lists the custom components |
| `/oui toast <player> <title> \| <text> [\| icon]` | admin | Shows a toast to a player |
| `/oui map <player> …` | admin | Test hooks: `info`, `point x y`, `click x y`, `release`, `hits`, `scroll n`, `type text`, `shot [name]` (maps only), `hotkey`, `npc`; `on:me`, `on:npc` or `on:<board>` first picks the wall |
| `/<shortcut>` | use | Each key under `shortcuts:` in `config.yml`; by default `/quests`, `/menu`, `/shop`, `/settings`, `/tutorial` |

**Keys:** aim with the crosshair and left- or right-click. The mouse wheel moves a hovered Slider
or turns the pages. **T** and chat type into a selected Input. **F** toggles the hotkey screen,
and **Sneak + F** shows or toggles the HUD sidebar.

</details>

### Configuration

<details>
<summary><b><code>plugins/OpenUI/config.yml</code></b></summary>

| Key | Default | Meaning |
|---|---|---|
| `anthropic-api-key` | `""` | Key for the built-in Claude model. Empty: the `ANTHROPIC_API_KEY` environment variable |
| `model` | `claude-opus-5-5` | The Claude model |
| `effort` | `low` | `low`, `medium` or `high`. Lower streams faster |
| `max-tokens` | `8000` | The maximum length of an answer |
| `map-screen.columns` / `.rows` | `5` / `3` | Personal wall size in maps (2–8 × 2–6) |
| `map-screen.distance` | `3` | Minimum distance from the player to a personal wall (blocks) |
| `map-screen.scale` | `0.7` | Blocks per map of a personal wall (displays) |
| `map-screen.text-size` | `1.0` | Text size on personal walls and NPC bubbles (1 is about 1.1° of the view per line) |
| `map-screen.max-zoom` | `1.4` | How far boards zoom in when their content fits one page |
| `map-screen.theme` | `burn` | A file in `themes/` |
| `map-screen.download-client-assets` | `true` | Fetch the client jar once (font, icons, textures) |
| `renderer` | `displays` | `displays` or `maps` |
| `hotkey-screen` | `questlog` | The screen behind **F**. `""` gives the key back to swap-hands |
| `hotkey-screens.<world>` | (none) | The **F** screen for one world |
| `shortcuts.<command>` | `quests: questlog`, `menu: hub`, `shop: shop`, `settings: oui-settings`, `tutorial: oui-tutorial` | Chat commands that open a screen |
| `player-settings` | `oui-settings` | The screen behind the gear button on every menu. `""` hides the gear |
| `player-defaults.size` | `normal` | `small`, `normal`, `large`: text size on menus and bubbles |
| `player-defaults.sidebar` | `auto` | `auto` (shows for a few seconds when it changes), `on`, `off` |
| `player-defaults.side` | `right` | `right` or `left`: where the sidebar sits |
| `player-defaults.toasts` | `"7"` | `"4"`, `"7"`, `"12"`: seconds a toast stays |
| `player-defaults.typing` | `"on"` | Whether NPC text types out |
| `player-defaults.sounds` | `"on"` | UI sounds: clicks, page turns, talking blips |
| `tutorial.on-join` | `true` | Show the tutorial once to every new player |
| `tutorial.delay-seconds` | `4` | Seconds after joining |
| `tutorial.screen` | `oui-tutorial` | The screen shown |
| `npc-skin` | `""` | The default skin for `/oui npc` and `spawnNpc` |
| `npc-wall.columns` / `.rows` | `4` / `2` | NPC wall size in maps |
| `npc-wall.scale` | `0.75` | Blocks per map of an NPC wall (displays) |
| `npc-wall.distance` | `2.0` | How far from the player's eyes the bubble floats |
| `npc-wall.close-distance` | `6` | How far the player can walk from the NPC before the talk ends |

Players change their own settings on the settings screen (the gear on every menu, or
`/oui settings`); they are saved with the player. The settings screen also has a setup check
that tells each player which modules work on this server and what to do if one does not.

OpenUI writes into `plugins/OpenUI/`: `screens/`, `components/` and `themes/` (bundled files are
copied only if missing, so your edits stay), `boards.yml`, `cache/` (client assets), and
`library.json` and `system-prompt.txt` (the current component spec and prompt).

</details>

<p>
<img src="docs/img/tutorial.png" width="410" alt="A tutorial step: progress dots 2 of 7, a big ender eye icon, the title 'Look and click', a short text and a strip 'Click the middle button', with Back, Click me and Next buttons">
<img src="docs/img/settings.png" width="410" alt="The player's settings on the Setup check tab: a progress bar 'Everything works 7 / 7' and the first page of modules (renderer, menu, sidebar, pop-ups, characters), each with an icon and what it does">
</p>

### Troubleshooting and FAQ

<details>
<summary><b>Problems and answers</b></summary>

| Problem | What to do |
|---|---|
| "No screen X" | `/oui list` shows the screen names. A file name may contain only letters, digits, `-` and `_` |
| A screen shows nothing or only part of itself | Look in the console for `[screen:<name>] <code> @<statement>: …`. A statement that is never defined renders as nothing |
| "Finish this first" in the action bar | A `required` screen is open. Finish it, or `/oui close` |
| "Assistant not configured" or "No Anthropic credentials" | Set `anthropic-api-key` or `ANTHROPIC_API_KEY`, or install a plugin that sets a model |
| "No screen in this answer" | The model answered with text only. The console logs `the stream … ended without a screen` |
| `/oui hud` says "No such screen (or the maps renderer is on)" | HUD panels need `renderer: displays` |
| The sidebar shows only for a moment | The player's sidebar setting is `auto`. They switch it to "Always" in their settings, or set `player-defaults.sidebar: on` |
| No item icons, or a plain font | The server could not download the client jar (offline, or `download-client-assets: false`) |
| A bundled screen looks old after an update | Bundled files are copied only if missing. Delete the file to get the new one |
| A template component is ignored | The file name must be the component name with a capital first letter, like `QuestCard.oui` |
| Display entities are left over after a crash | They carry the tag `oui-wall`: `/kill @e[tag=oui-wall]` |
| Clicking an NPC does nothing | It needs the scoreboard tag `oui:<screen>`, and that screen file must exist |
| Do players need a mod or a resource pack? | No. Everything is vanilla entities, maps and chat |
| Can other players see my menu or my input? | No. Walls, boards and NPC bubbles are drawn per player, and typed values are not sent to chat |

</details>

---

## Project structure and development

```
lang/      OpenUI Lang as a plain Java library: lexer, streaming parser, evaluator, runtime,
           validation rules, merge, serializer. Tests in lang/src/test
plugin/    The renderer, the Paper plugin "OpenUI" (package dev.oui.paper)
  OpenUIPlugin   commands, events, walls, boards, NPCs, HUD, toasts, public API
  Session        one program for one player: stream, runtime, forms, actions
  Wall           placement, crosshair cursor, clicks, chat input, pages, zoom, typewriter
  Painter        layout and drawing of all components; Painter.Ctx for custom components
  McLibrary      the component library (JSON spec) and the system prompt
  Components     custom components (templates and Java renderers)
  Theme          design tokens from themes/*.yml
  Surface        drawing interface: DisplaySurface + DisplayBackend, PixelSurface + MapBackend
  Assistant      conversations with a Model; Claude is the built-in one
  ServerTools    built-in Query/Mutation tools;  Npcs  NPCs and name tags;  Prefs  player settings
  resources/     config.yml, plugin.yml, bundled screens/, themes/, components/
demo/      OPTIONAL demo plugin "OpenUIDemo", built only on the public API (demo/README.md)
dev/       Dev scripts: hot-reload server (dev.mjs), RCON client, test client launcher
```

**Tests.**

```bash
./gradlew :plugin:test     # every Oracle answer and the terminal: parse, stream, render; the prose filter
./gradlew :lang:test       # conformance fixtures, interactions, streaming property test, regressions
```

The conformance fixtures of the OpenUI Lang 1.0 specification are included under
`lang/src/test/resources/fixtures/` (a copy from the OpenUI repository, MIT License), so both
commands run from a fresh clone.

**Development server.** `node dev/dev.mjs` runs a Paper dev server in `run/` and rebuilds and
reloads the plugin on every source change. Screen, theme and component files under
`run/plugins/OpenUI/` reload without a rebuild.

---

## For the judges

| Criterion | Where to look |
|---|---|
| **Spec coverage** | [Spec coverage](#spec-coverage) above. The language is in `lang/src/main/java/dev/oui/lang/` (`Parser`, `Statements`, `ExprParser`, `Evaluator`, `Js`, `Runtime`, `Rules`, `Merge`, `Serializer`). Tests: `lang/src/test/java/dev/oui/lang/` (`ConformanceTest`: 59 program cases, `InteractionTest`: 12 replays, `RegressionTest`). Run `./gradlew :lang:test` after cloning the fixtures. In the game, the bundled screens use every component: `/oui list`, then `/oui open <screen>` |
| **Streaming quality** | In the game: the Oracle (`/hub orin` in the demo, works without a key) and `/oui play <screen>`. Code: `Parser.Stream` (incremental parse, implicit closing), `Session` (throttled repaint, queries after the end, error screen), `Wall` (typewriter, caret, zoom kept while streaming), `Painter` (no rebalancing while streaming), `Assistant.Preamble` (prose filter). Tests: `StreamingPropertyTest`, `ProgramsTest` |
| **Code quality** | The split: `lang/` knows nothing of Minecraft; the painter draws only through `Surface`, so two backends share all layout code; the demo uses only the public API. Themes are data, not code: five looks share one painter, and a screen or a player can pick one. Extension points: `Model`, `registerTool`, `registerComponent`, template components, themes. Model-written programs are treated as untrusted: permission checks in tools, `@RunCommand` with the player's own permissions, `http(s)` links only, a time limit on `pattern`, plain text on error screens |

---

## Credits

- **OpenUI Lang**, its specification and its conformance fixtures: [openui.com](https://www.openui.com)
  and the [OpenUI repository](https://github.com/thesysdev/openui).
- The default theme follows the look of the *Burn The Chat* buildathon.
- The Minecraft font, item icons and textures are not shipped. Each server downloads them from
  Mojang's official client jar.
- The built-in model uses the [Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java).
- The demo can use the third-party map **"Mini Hub" from planetminecraft.com** as its hub (credit
  to its author). The map is not in this repository; without it the demo builds its own plaza.
- Minecraft is a trademark of Mojang Studios. This project is not affiliated with Mojang or
  Microsoft.
