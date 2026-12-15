// Records the test client while RCON steps run: node dev/rec.mjs <cap.ps1> <outDir> <seconds> <step>...
// A step is an RCON command or a pause in ms (like dev/t.mjs). Frames are named f<index>_<ms>.bmp.
import { spawn } from "node:child_process";
import { rcon } from "./rcon.mjs";
const [cap, dir, secs, ...steps] = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const p = spawn("pwsh", [cap, dir, secs], { stdio: "inherit" });
const done = new Promise((r) => p.on("exit", r));
await sleep(1200); // pwsh start-up
for (const s of steps) {
  if (/^\d+$/.test(s)) await sleep(+s * (+process.env.SLOW || 1));
  else { try { const r = await rcon(s); if (process.env.REC_LOG) console.log("> " + s + "\n" + r); } catch (e) { console.log("! " + s + ": " + e.message); } }
}
await done;
