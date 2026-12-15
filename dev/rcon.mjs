// Minimal Source RCON client (the protocol Minecraft servers speak on rcon.port).
import net from "node:net";

export async function rcon(command, { host = "127.0.0.1", port = 25575, password = "openui-dev", timeoutMs = 5000 } = {}) {
  return new Promise((resolve, reject) => {
    const socket = net.connect(port, host);
    let buf = Buffer.alloc(0);
    let authed = false;
    const timer = setTimeout(() => { socket.destroy(); reject(new Error("rcon timeout")); }, timeoutMs);

    const send = (id, type, body) => {
      const payload = Buffer.from(body, "utf8");
      const packet = Buffer.alloc(14 + payload.length);
      packet.writeInt32LE(10 + payload.length, 0);
      packet.writeInt32LE(id, 4);
      packet.writeInt32LE(type, 8);
      payload.copy(packet, 12);
      socket.write(packet);
    };

    socket.on("connect", () => send(1, 3, password));
    socket.on("error", (e) => { clearTimeout(timer); reject(e); });
    socket.on("data", (chunk) => {
      buf = Buffer.concat([buf, chunk]);
      while (buf.length >= 4) {
        const len = buf.readInt32LE(0);
        if (buf.length < len + 4) return;
        const id = buf.readInt32LE(4);
        const body = buf.toString("utf8", 12, 4 + len - 2);
        buf = buf.subarray(len + 4);
        if (!authed) {
          if (id === -1) { clearTimeout(timer); socket.destroy(); return reject(new Error("rcon auth failed")); }
          authed = true;
          send(2, 2, command);
        } else if (id === 2) {
          clearTimeout(timer);
          socket.end();
          return resolve(body.replace(/§./g, ""));
        }
      }
    });
  });
}

// CLI: node dev/rcon.mjs <command...>
if (import.meta.url === `file:///${process.argv[1].replace(/\\/g, "/")}` || process.argv[1]?.endsWith("rcon.mjs")) {
  const cmd = process.argv.slice(2).join(" ");
  if (cmd) rcon(cmd).then((r) => console.log(r), (e) => { console.error(e.message); process.exit(1); });
}
