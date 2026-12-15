// Vanilla test client: downloads the official Minecraft client for a version and starts it
// with an offline dev profile that joins the local dev server. No mods, no account login:
// the dev server runs with online-mode=false. Only for local testing.
//
//   node dev/client.mjs [version] [--name OuiTester] [--no-join]
import { spawn } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const args = process.argv.slice(2);
const version = args.find((a) => !a.startsWith("--") && !args[args.indexOf(a) - 1]?.startsWith("--name")) ?? "26.3";
const name = args.includes("--name") ? args[args.indexOf("--name") + 1] : "OuiTester";
const dir = path.join(root, "dev", "client");
const java = process.env.OUI_JAVA ?? path.join(root, ".tools", "jbr25", "bin", process.platform === "win32" ? "java.exe" : "java");
const osName = process.platform === "win32" ? "windows" : process.platform === "darwin" ? "osx" : "linux";
const arch = process.arch === "arm64" ? "arm64" : "x86_64";

const log = (...a) => console.log("[client]", ...a);

async function json(url) { const r = await fetch(url); if (!r.ok) throw new Error(`${r.status} ${url}`); return r.json(); }

async function download(url, file, sha1) {
  if (fs.existsSync(file) && (!sha1 || sha1File(file) === sha1)) return;
  fs.mkdirSync(path.dirname(file), { recursive: true });
  for (let i = 0; i < 3; i++) {
    const r = await fetch(url);
    if (r.ok) {
      const buf = Buffer.from(await r.arrayBuffer());
      if (!sha1 || crypto.createHash("sha1").update(buf).digest("hex") === sha1) { fs.writeFileSync(file, buf); return; }
    }
  }
  throw new Error(`download failed: ${url}`);
}
const sha1File = (f) => crypto.createHash("sha1").update(fs.readFileSync(f)).digest("hex");

async function pool(items, n, fn) {
  let i = 0;
  await Promise.all(Array.from({ length: n }, async () => { while (i < items.length) await fn(items[i++]); }));
}

function allowed(rules) {
  if (!rules) return true;
  let ok = false;
  for (const r of rules) {
    let match = true;
    if (r.os?.name && r.os.name !== osName) match = false;
    if (r.os?.arch && r.os.arch !== (process.arch === "x64" ? "x86" : process.arch) && r.os.arch !== arch) match = false;
    if (r.features) match = false; // demo mode, custom resolution, quick play variants: handled by us
    if (match) ok = r.action === "allow";
  }
  return ok;
}

const manifest = await json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
const entry = manifest.versions.find((v) => v.id === version);
if (!entry) throw new Error(`unknown version ${version}`);
const meta = await json(entry.url);
log(`Minecraft ${version}, java ${meta.javaVersion?.majorVersion}`);

const libDir = path.join(dir, "libraries");
const classpath = [];
const libs = meta.libraries.filter((l) => allowed(l.rules) && l.downloads?.artifact);
await pool(libs, 8, async (l) => {
  const file = path.join(libDir, l.downloads.artifact.path);
  await download(l.downloads.artifact.url, file, l.downloads.artifact.sha1);
});
for (const l of libs) classpath.push(path.join(libDir, l.downloads.artifact.path));
const clientJar = path.join(dir, "versions", version, `${version}.jar`);
await download(meta.downloads.client.url, clientJar, meta.downloads.client.sha1);
classpath.push(clientJar);

const assetIndex = await json(meta.assetIndex.url);
const idxFile = path.join(dir, "assets", "indexes", `${meta.assetIndex.id}.json`);
fs.mkdirSync(path.dirname(idxFile), { recursive: true });
fs.writeFileSync(idxFile, JSON.stringify(assetIndex));
const objects = Object.values(assetIndex.objects);
let done = 0;
await pool(objects, 16, async (o) => {
  const sub = `${o.hash.slice(0, 2)}/${o.hash}`;
  await download(`https://resources.download.minecraft.net/${sub}`, path.join(dir, "assets", "objects", sub), o.hash);
  if (++done % 500 === 0) log(`assets ${done}/${objects.length}`);
});
log("files ready");

// A second test player gets its own game folder (options, logs), so both clients can run at once.
const gameDir = path.join(dir, name === "OuiTester" ? "game" : `game-${name}`);
fs.mkdirSync(gameDir, { recursive: true });
// Skip the first-run screens and keep the window a predictable size for screenshots.
const opts = path.join(gameDir, "options.txt");
if (!fs.existsSync(opts)) {
  fs.writeFileSync(opts, ["onboardAccessibility:false", "tutorialStep:none", "skipMultiplayerWarning:true", "joinedFirstServer:true",
    "pauseOnLostFocus:false", "narrator:0", "guiScale:2", "renderDistance:4", "fullscreen:false", "soundCategory_master:0.0", "lang:en_us"].join("\n"));
}

// Server list entry for the dev server with "Server Resource Packs: Enabled", so the menu pack
// loads without the accept prompt (quick play reuses the entry with the matching address).
fs.writeFileSync(path.join(gameDir, "servers.dat"), nbt({ servers: [{ name: "OpenUI dev", ip: "localhost:25565", acceptTextures: { byte: 1 } }] }));

function nbt(root) {
  const parts = [];
  const u16 = (n) => { const b = Buffer.alloc(2); b.writeUInt16BE(n); return b; };
  const i32 = (n) => { const b = Buffer.alloc(4); b.writeInt32BE(n); return b; };
  const str = (s) => { const b = Buffer.from(s, "utf8"); return Buffer.concat([u16(b.length), b]); };
  const type = (v) => (typeof v === "string" ? 8 : Array.isArray(v) ? 9 : v.byte !== undefined ? 1 : 10);
  const payload = (v) => {
    switch (type(v)) {
      case 8: return str(v);
      case 1: return Buffer.from([v.byte]);
      case 9: return Buffer.concat([Buffer.from([v.length ? type(v[0]) : 0]), i32(v.length), ...v.map(payload)]);
      default: return Buffer.concat([...Object.entries(v).map(([k, x]) => Buffer.concat([Buffer.from([type(x)]), str(k), payload(x)])), Buffer.from([0])]);
    }
  };
  parts.push(Buffer.from([10]), str(""), payload(root));
  return Buffer.concat(parts);
}

const uuid = crypto.createHash("md5").update(`OfflinePlayer:${name}`).digest("hex").replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, "$1-$2-$3-$4-$5");
const vars = {
  auth_player_name: name, version_name: version, game_directory: gameDir, assets_root: path.join(dir, "assets"),
  assets_index_name: meta.assetIndex.id, auth_uuid: uuid, auth_access_token: "0", clientid: "0", auth_xuid: "0",
  user_type: "legacy", version_type: "release", natives_directory: path.join(dir, "natives"),
  launcher_name: "oui-dev", launcher_version: "1", classpath: classpath.join(path.delimiter),
};
const sub = (s) => s.replace(/\$\{(\w+)\}/g, (_, k) => vars[k] ?? "");
const flat = (list) => list.flatMap((a) => (typeof a === "string" ? [a] : allowed(a.rules) ? [].concat(a.value) : []));

const jvmArgs = flat(meta.arguments.jvm).map(sub);
const gameArgs = flat(meta.arguments.game).map(sub);
gameArgs.push("--width", "1280", "--height", "720");
if (!args.includes("--no-join")) gameArgs.push("--quickPlayMultiplayer", "localhost:25565");

log(`launching as ${name}`);
const child = spawn(java, ["-Xmx1G", ...jvmArgs, meta.mainClass, ...gameArgs], { cwd: gameDir, stdio: "inherit" });
child.on("exit", (c) => { log("exited", c); process.exit(c ?? 0); });
