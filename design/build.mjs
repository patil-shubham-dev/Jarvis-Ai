// Assemble the review board from parts, then sanity-check tag balance.
// Usage: node design/build.mjs
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const dir = dirname(fileURLToPath(import.meta.url));
const parts = [
  "00-head",
  "01-verdict",
  "02-direction",
  "03-system",
  "04-mechanism",
  "05a-gallery-chat",
  "05b-gallery-chat",
  "06-gallery-settings",
  "07a-gallery-overlay",
  "07b-gallery-overlay",
  "07c-gallery-overlay",
  "08-bench",
  "09-audit",
  "10-scores",
  "11-method-footer",
];

const html = parts
  .map((name) => {
    const body = readFileSync(join(dir, "parts", `${name}.html`), "utf8");
    return body.replace(/^\uFEFF/, "");
  })
  .join("\n");

// Inline the stylesheets and local image assets so the board is one portable
// file. The modular sources remain the place to edit. The logo is embedded
// once as a CSS variable and referenced through a transparent placeholder,
// which avoids repeating the same 181 KB image ten times.
const BLANK_GIF = "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7";
let inlined = 0;
let standalone = html
  .replace(/<link rel="stylesheet" href="([^"]+)">/g, (_, href) => {
    const css = readFileSync(join(dir, href), "utf8").replace(/^\uFEFF/, "");
    inlined += 1;
    return `<style>\n/* ${href} */\n${css}\n</style>`;
  })
  .replace(/src="(assets\/[^"]+)"/g, (_, src) => {
    if (src === "assets/jarvis-logo.png") return `src="${BLANK_GIF}" data-logo`;
    const ext = src.split(".").pop().toLowerCase();
    const mime = {
      png: "image/png",
      jpg: "image/jpeg",
      jpeg: "image/jpeg",
      svg: "image/svg+xml",
      webp: "image/webp",
      gif: "image/gif",
    }[ext];
    if (!mime) return `src="${src}"`;
    const data = readFileSync(join(dir, src)).toString("base64");
    inlined += 1;
    return `src="data:${mime};base64,${data}"`;
  });

const logo = readFileSync(join(dir, "assets", "jarvis-logo-192.png")).toString("base64");
const logoStyle = `<style>
:root { --logo-art: url("data:image/png;base64,${logo}"); }
img[data-logo] { background-image: var(--logo-art); background-position: center; background-repeat: no-repeat; background-size: cover; }
</style>
`;
standalone = standalone.replace("</head>", `${logoStyle}</head>`);

const out = join(dir, "jarvis-ui-review.html");
writeFileSync(out, standalone, "utf8");

// Stack check. Ignores comments, doctype, void elements and self-closing tags.
const VOID = new Set([
  "area", "base", "br", "col", "embed", "hr", "img", "input",
  "link", "meta", "param", "source", "track", "wbr",
]);
const errors = [];
const stack = [];
const tagRe = /<!--[\s\S]*?-->|<!doctype[^>]*>|<\/?([a-zA-Z][a-zA-Z0-9-]*)((?:"[^"]*"|'[^']*'|[^>"'])*)>/gi;
let match;
let lastIndex = 0;
let line = 1;

while ((match = tagRe.exec(standalone)) !== null) {
  line += (standalone.slice(lastIndex, match.index).match(/\n/g) || []).length;
  lastIndex = match.index;
  const raw = match[0];
  if (raw.startsWith("<!") || raw.startsWith("<!--")) continue;
  const name = match[1].toLowerCase();
  const tail = match[2] || "";
  const closing = raw.startsWith("</");
  if (closing) {
    const top = stack.pop();
    if (!top) errors.push(`line ${line}: closing </${name}> with empty stack`);
    else if (top.name !== name) errors.push(`line ${line}: closing </${name}> but <${top.name}> opened at line ${top.line}`);
  } else if (!VOID.has(name) && !tail.trimEnd().endsWith("/")) {
    stack.push({ name, line });
  }
}
for (const open of stack) errors.push(`unclosed <${open.name}> opened at line ${open.line}`);

if (errors.length) {
  console.error(errors.join("\n"));
  process.exitCode = 1;
} else {
  const kb = (Buffer.byteLength(standalone, "utf8") / 1024).toFixed(1);
  console.log(`built ${out} · ${kb} KB · tags balanced · ${inlined} stylesheets inlined · logo deduped`);
}
