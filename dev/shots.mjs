// Screenshots of scripted states (npm run web must be running), in WebKit, the
// engine of the Mac window. Each state is loaded with window.desdemona.load,
// which merges an EDN map over the state and renders without running effects.
// Prints each page's status line and any console errors.
import { webkit } from "playwright";

const url = process.env.URL ?? "http://localhost:8280";
const dir = "docs/screenshots";

// A position as EDN from 8 rows of D, L and . (as test/desdemona/boards.cljc).
function pos(rows, toMove) {
  const cell = (ch) => (ch === "D" ? ":dark" : ch === "L" ? ":light" : "nil");
  const cells = rows.flatMap((r) => [...r.padEnd(8, ".")].map(cell));
  return `{:board [${cells.join(" ")}] :to-move :${toMove}}`;
}

const midgame = pos(
  [
    "........",
    "..L.....",
    "..LLLD..",
    "..DLDD..",
    "..DDLD..",
    "...LDL..",
    "....D...",
    "........",
  ],
  "dark",
);

// Dark has no move here; Light has.
const pass = pos(
  [
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLL",
    "LLLLLLLD",
    "LLLLLL..",
    "LLLLLL..",
  ],
  "dark",
);

const full = pos(
  [
    "DDDDDDDD",
    "DDDDDDDD",
    "DDLLDDDD",
    "DDLDLDDD",
    "LLLLDLDD",
    "LLLLDDDD",
    "LLLLLLLL",
    "LLLLLLLL",
  ],
  "light",
);

const shots = [
  { file: "opening.png", state: "{}" },
  {
    file: "midgame.png",
    state: `{:pos ${midgame} :show-legal? true :last-move {:cell 29 :side :dark :flipped [37]}
            :players {:dark :human :light :computer}}`,
  },
  {
    file: "pass.png",
    state: `{:pos ${pass} :notice {:kind :pass :side :dark} :last-move {:cell 46 :side :light :flipped []}}`,
  },
  {
    file: "thinking.png",
    state: `{:pos ${midgame} :players {:dark :computer :light :computer} :thinking? true
            :last-move {:cell 20 :side :light :flipped []}}`,
  },
  { file: "gameover.png", state: `{:pos ${full} :last-move {:cell 63 :side :light :flipped []}}` },
  { file: "narrow.png", state: `{:pos ${midgame} :show-legal? true}`, viewport: { width: 480, height: 600 } },
];

const browser = await webkit.launch();
for (const { file, state, viewport } of shots) {
  const page = await browser.newPage({
    viewport: viewport ?? { width: 720, height: 860 },
    deviceScaleFactor: 2,
  });
  page.on("console", (m) => {
    // cljs-devtools leaks in from ~/.clojure/deps.edn (docs/risk-check.md): known noise.
    if (/CLJS DevTools|Feature :formatters/.test(m.text())) return;
    if (m.type() === "error" || m.type() === "warning") console.log(`  console.${m.type()}: ${m.text()}`);
  });
  page.on("pageerror", (e) => console.log(`  pageerror: ${e.message}`));
  await page.goto(url);
  await page.locator(".board .cell").first().waitFor({ timeout: 10000 });
  await page.waitForFunction(() => window.desdemona?.load);
  await page.evaluate((edn) => window.desdemona.load(edn), state);
  const status = await page.locator(".status").innerText();
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth > innerWidth || document.documentElement.scrollHeight > innerHeight,
  );
  await page.screenshot({ path: `${dir}/${file}` });
  console.log(`${file}: "${status}"${overflow ? " OVERFLOW" : ""}`);
  await page.close();
}
await browser.close();
