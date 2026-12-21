import { readFileSync, writeFileSync } from "node:fs";

const entry = readFileSync("server.js", "utf8");

// Next patches these built-ins at startup. Bun AOT freezes any it sees no writes to.
const patches = [
  ...[
    "error",
    "assert",
    "debug",
    "dir",
    "dirxml",
    "group",
    "groupCollapsed",
    "groupEnd",
    "info",
    "log",
    "table",
    "trace",
    "warn",
  ].map(method => `console.${method}`),
  "globalThis.setImmediate",
  "globalThis.clearImmediate",
  "globalThis.fetch",
  "globalThis.Date",
  "Date.prototype.constructor",
  "Date.now",
  "Math.random",
  "process.nextTick",
];

// The compiled entry lives in Bun's virtual filesystem. Next needs the standalone directory on disk.
writeFileSync(
  "entry.js",
  [...patches.map(name => `${name} = ${name};`), entry.replaceAll("__dirname", "process.cwd()")].join("\n")
);
