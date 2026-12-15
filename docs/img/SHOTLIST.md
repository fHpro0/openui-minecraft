# Image shot list

Every image the READMEs reference, one entry each, with how it was actually captured (2026-12-15)
so it can be redone. Save the files in this folder under exactly these names. Nothing else in the
READMEs points into `docs/img/`.

## Common setup

- Server: the dev server (`./gradlew runDemo -Poffline`) with the Mini Hub map. Hub NPCs: Ari,
  Orin, Nova at the hub; Driftlands is the `skyblock` world.
- Client: vanilla 26.3, window 1280×720 (client area), GUI scale 2. Two offline accounts:
  `OuiTester` (camera, op) and `OuiTester2` (only for `wall-board.png`).
- Commands below are for RCON (`node dev/t.mjs "<cmd>"`); in game, add `/`.
- Clean frame, set once per world (the game rules are snake_case and per world):
  `gamerule send_command_feedback false`, `gamerule log_admin_commands false`,
  `gamerule advance_time false`, `gamerule advance_weather false`, `time set 6000`,
  `weather clear`; for the island prefix with `execute in minecraft:skyblock run ...`.
  Set them all back to `true` afterwards.
- Move the camera **inside the player's own world**:
  `execute as OuiTester at @s run tp @s <x y z yaw pitch>`. A bare `tp OuiTester ...` lands in
  the hub world, and from the island that is the void.
- Crosshair hidden (F1) for every shot; hover states come from the server hook
  `oui map OuiTester [on:@npc|on:lobby|on:poll] point <x> <y>` (`hits` lists the targets with
  their wall coordinates; `click`, `type` likewise). Clicks on walls were made with
  `pwsh dev/win.ps1 click <x> <y>` or the `click` hook.
- Capture: PrintWindow grabs of the client (1280×720), then crop and Lanczos scale only, saved
  as palette PNG (sharp). GIFs: frames grabbed at about 10 fps, every 2nd frame used (5 fps),
  one global 255-colour palette, last frame held 2 s, loop forever (gifenc).
- Server theme `burn` and the `displays` renderer. The demo screens pick their own look: the
  welcome board and Ari `vanilla`, Nova and the poll board `cyberpunk`, everything on the island
  `medieval`. Images 1, 3, 4, 11 and 12 were retaken on 2026-12-15 with these looks (cropped,
  not scaled); `wall-board.png` still shows the poll board in `burn`, from before.
- Crop rectangles below are `x,y,w,h` in the 1280×720 frame.

## 1. `hero.png` (1120×630)

The welcome board with the Control Room tile under the player's aim (tooltip "Live stats, alerts,
a poll") and Ari with her floating name tag. No speech bubble: during a talk the name tags hide,
and the bubble always sits between Ari and the view centre, so it cannot share the frame with
the board cleanly.

- `execute as OuiTester at @s run tp @s -3.5 43.5 1.5 198 3`
- `oui map OuiTester on:lobby point 315 205`
- Crop `112,60,1120,630`, no scaling.

## 2. `example-server.png` (800×450)

The four-line example from the README hook.

- Save the README example as `run/plugins/OpenUI/screens/server.oui` (remove it afterwards).
- Second player online so the count reads 2 / 5 (this server's max is 5).
- `execute as OuiTester at @s run tp @s -3.5 43 -7.5 180 -3`, `oui open server OuiTester`,
  hover Close with `point` (take the coordinates from `hits`).
- Crop `240,130,800,450`.

## 3. `demo-driftlands.png` (768×432)

Bram the merchant on the island dock, his Buy tab with the tile grid, Oak Sapling hovered,
25 coins; Captain Lio behind. The HUD sidebar hides while an NPC talks, so it is not in this
shot (it is in `wall-hud-toast.png`).

- `island as:OuiTester`, click through Mira's intro.
- `execute as OuiTester at @s run tp @s 1029.7 101 0.7 -128 6`, `oui map OuiTester npc`
  (opens the nearest NPC), click "Buy supplies" (`win.ps1 click 202 242`).
- `oui hud off OuiTester` (removes the speck a folded sidebar leaves), then
  `oui map OuiTester on:@npc point 111 265`.
- Crop `384,66,768,432`.

## 4. `demo-control-room.png` (768×432)

Nova's wall on the Live tab, Players tab hovered (tooltip "Who is online"), Online 2 / 5.

- `hub as:OuiTester nova`, `execute as OuiTester at @s run tp @s -1.7 43 4.9 24 3`.
- Wait 45 s on the Live tab (the chart then has four bars: -40s, -25s, -10s, now).
- `oui map OuiTester on:@npc point 216 361`.
- Crop `262,108,768,432`.

## 5. `demo-oracle.gif` (720×405, 48 frames, about 11.3 s)

Orin's wall written by the model in replay mode (no API key): the Oracle menu with the
Dashboard tile, then the answer types in with a caret (stats read 0 / 0 while streaming), and
the live data arrives at the end (1 / 5). The final layout is paged (1 / 2).

- `hub as:OuiTester orin`, then `execute as OuiTester at @s run tp @s -5.56 43 1.09 129 9`.
- Start recording (full window, about 10 fps), then
  `oui map OuiTester on:@npc click 132 85` (the Dashboard tile; `hits` lists it), record 15 s.
- Edit: the first 0.5 s (menu, frames 0, 2, 4), then cut the idle wait (empty wall with only a
  caret, about 1.6 s) and continue from the first text (2.1 s) to 10.9 s at 5 fps (every 2nd
  frame), 2 s hold on the last frame. Crop `230,30,800,450` (Orin and the wall, the welcome
  board out of frame), scaled to 720.
- The every-2nd-frame step skips the one broken transition frame at the end of the stream
  (about 10.4 s); check the contact sheet when redoing this.

## 6. `streaming.gif` (640×423, 48 frames, about 11.4 s)

`/oui play` replaying the bundled `status` screen: the wall opens, the caret, the cards fill in
top to bottom, and the content zooms out in steps as it grows so it stays on one page (no
pager).

- `execute as OuiTester at @s run tp @s -3.5 43 -7.5 180 -3`.
- Start recording with the crop `330,140,620,410` (the wall only), then
  `oui play status OuiTester 10` (10 characters per tick, so it fits in about 9 s).
- Frames from 0.59 s (the wall opening) to 10.0 s, every 2nd frame (5 fps), 2 s hold, scaled
  to 640. The step skips the one broken transition frame at the end of the stream (about
  9.5 s); check the contact sheet when redoing this.

## 0. `themes.png` (1280×800)

Nova's Control Room on the Live tab in four looks, 2×2: cyberpunk, vanilla, medieval, burn.

- `execute as OuiTester at @s run tp @s -1.7 43 4.9 24 3`, `oui map OuiTester npc`.
- For each look: shot, then click the **Look** button. Its position changes with the theme, so
  read it from `oui map OuiTester on:@npc hits` every time. Move the cursor off the button
  (`point 200 150`) before the shot.
- `pwsh dev/sheet.ps1 docs/img/themes.png 2 300,90,640,400 <cyberpunk> <vanilla> <medieval> <burn>`.

## 7–9. `theme-burn.png`, `theme-cyberpunk.png`, `theme-vanilla.png`, `theme-medieval.png`, `theme-blueprint.png` (680×383 each)

The hub screen in the five themes, same spot (north colonnade, so pillars show through the
blueprint glass). Biome reads `the_void` there.

- `execute as OuiTester at @s run tp @s -3.5 43 -7.5 180 -3`
- For each theme: `oui theme <name>`, `oui open hub OuiTester`.
- Crop `300,165,680,383` (16:9). Switch back: `oui theme burn`.

## 10. `wall-board.png` (720×816)

The poll board seen by both players, stacked vertically with a 6 px dark gap, no labels. Each
copy shows the same totals (1 / 1 / 0) and its own tick.

- OuiTester votes Parkour, OuiTester2 votes PvP arena (click on the board, `on:poll click`).
- Both at `-2.4 43 6.1`, yaw -90, pitch -12 (each with
  `execute as <player> at @s run tp @s ...`), F1 in both clients.
- Crop `260,228,720,405` from each, then stack.

## 11. `wall-bubble.png` (960×540)

Ari's bubble on its second line (after "Tell me more"), "Bye!" hovered, Orin in the
background. Other NPCs' name tags hide during a talk.

- `hub as:OuiTester ari`, `execute as OuiTester at @s run tp @s 2 43 -4 32 3`.
- Click "Tell me more", then `oui map OuiTester on:@npc point 300 191`.
- Crop `60,98,1104,621`, scaled to 960.

## 12. `wall-hud-toast.png` (896×504)

The island view with the sidebar (coins 25, level 2, Quest 2/5 "Stone from Nothing" 9/16) and
the toast, which appears at the top, left of the sidebar.

- Quest state: the island intro done, Timber reward claimed; logs and cobblestone placed with
  `setblock` and broken with `demo as:OuiTester break <x y z>`.
- `execute as OuiTester at @s run tp @s 1025.5 101 1.5 155 -2`,
  `oui hud island-hud OuiTester`, then
  `oui toast OuiTester Event tonight | The arena opens at 8 pm | bell`.
- Crop `160,0,1120,630`, scaled to 896.

## 13. `first-screen.png` (680×383)

The `hello.oui` from "Your first screen", taken on the island (biome `dripstone_caves`; in the
hub it reads `the_void`).

- Save the README's `hello.oui` to `run/plugins/OpenUI/screens/hello.oui` (remove it afterwards),
  `oui open hello OuiTester`, hover Close with `point`.
- Crop `300,165,680,383`.

## 14. `form-validation.png` (680×383)

The bundled Profile settings form: Nickname "Skyler" (valid), E-mail "not-an-email" with
"Please enter a valid email", PvP on, render distance 24, English, Save hovered.

- `execute as OuiTester at @s run tp @s -3.5 43 -7.5 180 -3`, `oui open settings OuiTester`.
- Click the Nickname field, `oui map OuiTester type Skyler`; click the E-mail field,
  `oui map OuiTester type not-an-email`; toggle PvP, pick English, set the slider; click Save;
  `point` at Save.
- Crop `300,165,680,383`.

## 15. `tutorial.png` (680×383)

Step 2 of 7, "Look and click", Click me hovered.

- `oui tutorial OuiTester reset`, `oui tutorial OuiTester`, click Next (`win.ps1 click 185 226`),
  `point` at Click me.
- Crop `300,165,680,383`. Afterwards finish the tutorial or `oui close OuiTester`.

## 16. `settings.png` (680×383)

Your settings, Setup check page 1 of 2: "Everything works 7 / 7" and the modules (Renderer,
Menu (F), Sidebar, Pop-ups, Characters), "Look & feel" hovered. The "Try it" card with the test
buttons is on page 2.

- `oui settings OuiTester`, click Setup check (`win.ps1 click 185 300`),
  `point 165 246` (Look & feel). Text size Normal, displays renderer.
- Crop `300,165,680,383`.
