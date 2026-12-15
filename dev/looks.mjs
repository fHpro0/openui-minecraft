// Records the Control Room while the Look button is clicked through all themes: node dev/looks.mjs <cap.ps1> <outDir>
import { spawn } from "node:child_process";
import { rcon } from "./rcon.mjs";
const [cap, dir] = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const p = spawn("pwsh", [cap, dir, "14"], { stdio: "inherit" });
const done = new Promise((r) => p.on("exit", r));
const t0 = Date.now();
await sleep(3000);
for (let i = 0; i < 4; i++) {
  const hits = await rcon("oui map OuiTester on:@npc hits");
  const m = hits.match(/(\d+),(\d+) act:Look/);
  if (!m) { console.log("no Look button: " + hits); break; }
  await rcon(`oui map OuiTester on:@npc point ${m[1]} ${m[2]}`); await sleep(350);
  await rcon(`oui map OuiTester on:@npc click ${m[1]} ${m[2]}`);
  console.log("click", i, (Date.now() - t0) / 1000);
  await sleep(200); await rcon("oui map OuiTester on:@npc point 200 120"); await sleep(2000);
}
await done;
