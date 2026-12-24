import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// Runs the Moksha CLI from MOKSHA_HOME, or from the Moksha checkout that contains this repository.
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const cli = home => join(home, 'cli/moksha/bin/moksha.mjs');

function find() {
  if (process.env.MOKSHA_HOME) return process.env.MOKSHA_HOME;
  for (let at = root; dirname(at) !== at; at = dirname(at)) if (existsSync(cli(at))) return at;
}

const home = find();
if (!home || !existsSync(cli(home))) {
  console.error('Set MOKSHA_HOME to a Moksha checkout.');
  process.exit(1);
}
const [verb, ...rest] = process.argv.slice(2);
const run = spawnSync(process.execPath, [cli(home), 'applet', verb, '.', ...rest], { cwd: root, stdio: 'inherit' });
process.exit(run.status ?? 1);
