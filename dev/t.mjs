// Test driver: runs RCON commands in order; a bare number is a pause in ms.
//   node dev/t.mjs "oui open hub OuiTester" 800 "oui map OuiTester info"
//   node dev/t.mjs --wait OuiTester      waits until the server answers and that player is online
import { rcon } from "./rcon.mjs";
const args = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
if (args[0] === "--wait") {
  for (let i = 0; i < 200; i++) {
    try { const r = await rcon("list"); if (!args[1] || r.includes(args[1])) { console.log(r); process.exit(0); } } catch {}
    await sleep(2000);
  }
  console.log("timeout"); process.exit(1);
}
for (const a of args) {
  if (/^\d+$/.test(a)) await sleep(+a);
  else { try { console.log("> " + a + "\n" + (await rcon(a))); } catch (e) { console.log("> " + a + "\n! " + e.message); } }
}
