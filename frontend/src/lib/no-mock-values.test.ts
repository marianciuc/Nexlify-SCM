import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';

import { describe, expect, it } from 'vitest';

/**
 * Usability checklist NFR-010 item 4 (vault note 16 §7): no mock values on screens. Screens and routes must not
 * invent data (`Math.random`) or carry the prototype's sample order number; demo data lives in `src/api/**fixtures*`
 * behind `fixturesEnabled()`.
 */
const ROOT = join(__dirname, '..');
const SCANNED = ['routes', 'features'];
const FORBIDDEN: { pattern: RegExp; why: string }[] = [
  { pattern: /Math\.random\s*\(/, why: 'invented values (use server data, or crypto for ids)' },
  { pattern: /ORD-2026-0891/, why: 'prototype sample order number' },
];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.(test|spec)\./.test(name) ? [path] : [];
  });
}

describe('no mock values in screens (note 16 §7 p. 4)', () => {
  it.each(SCANNED)('src/%s is clean', (dir) => {
    const hits: string[] = [];
    for (const file of sources(join(ROOT, dir))) {
      readFileSync(file, 'utf8')
        .split('\n')
        .forEach((line, i) => {
          for (const { pattern, why } of FORBIDDEN) if (pattern.test(line)) hits.push(`${relative(ROOT, file)}:${i + 1} — ${why}`);
        });
    }
    expect(hits).toEqual([]);
  });
});
