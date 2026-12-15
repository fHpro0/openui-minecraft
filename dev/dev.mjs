// Dev loop: starts the Paper dev server and hot-reloads the plugin on every source change.
//
//   node dev/dev.mjs            server + watcher (type server commands into this terminal)
//   node dev/dev.mjs --no-server  watcher only, for a server you started yourself
//
// Code changes: rebuild -> PlugManX unload -> swap jar -> load (about 2-4 s, state resets).
// Screen changes (run/plugins/OpenUI/screens/*.oui): the plugin reloads those itself, instantly.
import { spawn, spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { rcon } from "./rcon.mjs";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const isWin = process.platform === "win32";
const gradlew = path.join(root, isWin ? "gradlew.bat" : "gradlew");
const env = { ...process.env, OUI_JDK: process.env.OUI_JDK ?? path.join(root, ".tools", "jbr25") };
// The plugin and the demo game built on it (demo/: hub + Driftlands skyblock).
const jars = [
  { name: "OpenUI", built: path.join(root, "plugin", "build", "libs", "OpenUI.jar") },
  { name: "OpenUIDemo", built: path.join(root, "demo", "build", "libs", "OpenUIDemo.jar") },
].map((j) => ({ ...j, live: path.join(root, "run", "plugins", j.name + ".jar") }));
const watchDirs = ["lang/src/main", "plugin/src/main", "demo/src/main"].map((d) => path.join(root, d));

const log = (...a) => console.log("\x1b[36m[dev]\x1b[0m", ...a);

function build() {
  const r = spawnSync(gradlew, [":plugin:shadowJar", ":demo:jar", "-q", "--console=plain"], { cwd: root, env, stdio: "inherit", shell: isWin });
  return r.status === 0;
}

async function waitForRcon(tries = 120) {
  for (let i = 0; i < tries; i++) {
    try { await rcon("list"); return true; } catch { await new Promise((r) => setTimeout(r, 1000)); }
  }
  return false;
}

let busy = false, again = false;
async function reload() {
  if (busy) { again = true; return; }
  busy = true;
  try {
    const t0 = Date.now();
    log("change detected, building...");
    if (!build()) { log("\x1b[31mbuild failed, keeping the running version\x1b[0m"); return; }
    // The demo depends on OpenUI: unload it first, load it last.
    for (const j of [...jars].reverse()) {
      try { log(await rcon("plugman unload " + j.name)); } catch (e) { log("unload skipped:", e.message); }
    }
    for (const j of jars) fs.copyFileSync(j.built, j.live);
    for (const j of jars) {
      try { log(await rcon("plugman load " + j.name)); } catch (e) { log("load failed:", e.message); }
    }
    log(`reloaded in ${Date.now() - t0} ms`);
  } finally {
    busy = false;
    if (again) { again = false; reload(); }
  }
}

let timer;
for (const dir of watchDirs) {
  fs.watch(dir, { recursive: true }, (_e, file) => {
    if (!file || file.endsWith("~")) return;
    clearTimeout(timer);
    timer = setTimeout(reload, 300);
  });
}

if (!build()) process.exit(1);
fs.mkdirSync(path.dirname(jars[0].live), { recursive: true });
for (const j of jars) fs.copyFileSync(j.built, j.live);

if (!process.argv.includes("--no-server")) {
  const server = spawn(gradlew, [":runServer", "--console=plain", "-q"], { cwd: root, env, stdio: ["pipe", "inherit", "inherit"], shell: isWin });
  process.stdin.pipe(server.stdin);
  server.on("exit", (code) => { log("server exited", code); process.exit(code ?? 0); });
  const stop = () => { rcon("stop").catch(() => server.kill()); };
  process.on("SIGINT", stop);
  process.on("SIGTERM", stop);
  waitForRcon().then((ok) => log(ok ? "server up, watching for changes" : "rcon not reachable, hot reload disabled"));
} else {
  log("watching for changes");
}
