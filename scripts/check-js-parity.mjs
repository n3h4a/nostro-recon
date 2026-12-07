// Checks that the browser build (TeaVM output) behaves exactly like the Java engine: the same generated
// statement and ledger files, and the same reconciliation, byte for byte.
// Usage: node scripts/check-js-parity.mjs <recon.js> <java-results.json>
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const [jsPath, expectedPath] = process.argv.slice(2);
const context = { window: {}, console };
context.globalThis = context;
context.self = context; // the UMD wrapper attaches main() to `self`, as in a browser
vm.createContext(context);
vm.runInContext(readFileSync(jsPath, 'utf8') + '\nmain([]);', context);
const recon = context.window.nostroRecon;

const expected = JSON.parse(readFileSync(expectedPath, 'utf8'));
let checks = 0;
const failures = [];
for (const [key, java] of Object.entries(expected)) {
  const [seed, cases, ccy] = key.split('-');
  const generated = recon.generate(Number(seed), Number(cases), ccy);
  checks++;
  if (generated !== java.generated) { failures.push(key + ' generate'); continue; }
  const files = JSON.parse(generated);
  checks += 2;
  if (recon.reconcile(files.camt053, files.ledger, 2, '', 5) !== java.camt053) failures.push(key + ' camt.053');
  if (recon.reconcile(files.mt940, files.ledger, 3, '75', 4) !== java.mt940) failures.push(key + ' MT940');
}
console.log(`${checks - failures.length}/${checks} checks: browser build output identical to Java`);
for (const f of failures) console.log('  MISMATCH', f);
process.exit(failures.length ? 1 : 0);
