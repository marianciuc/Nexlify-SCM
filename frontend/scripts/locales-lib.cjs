/**
 * Shared helpers for the locale scripts.
 * Locales live in src/locales/{lng}/{file}.json (one file per workspace, spec decision C-1)
 * and are deep-merged into a single `translation` namespace — the same merge src/lib/i18n-resources.ts does.
 */
const fs = require('fs');
const path = require('path');

const LOCALES_DIR = path.join(__dirname, '../src/locales');
const REFERENCE_LOCALE = 'pl';
const LOCALE_ORDER = ['pl', 'en', 'ru'];

const isObject = v => typeof v === 'object' && v !== null && !Array.isArray(v);

function deepMerge(target, source, file, prefix = '') {
    for (const [key, value] of Object.entries(source)) {
        const full = prefix ? `${prefix}.${key}` : key;
        if (isObject(value)) {
            if (target[key] !== undefined && !isObject(target[key])) {
                throw new Error(`${file}: key "${full}" collides with a string defined in another file`);
            }
            target[key] = deepMerge(target[key] || {}, value, file, full);
        } else {
            if (target[key] !== undefined) {
                throw new Error(`${file}: key "${full}" is defined in more than one file`);
            }
            target[key] = value;
        }
    }
    return target;
}

function listLocales() {
    const found = fs
        .readdirSync(LOCALES_DIR)
        .filter(item => fs.statSync(path.join(LOCALES_DIR, item)).isDirectory());
    return [...LOCALE_ORDER.filter(l => found.includes(l)), ...found.filter(l => !LOCALE_ORDER.includes(l)).sort()];
}

function listFiles(locale) {
    return fs
        .readdirSync(path.join(LOCALES_DIR, locale))
        .filter(f => f.endsWith('.json'))
        .sort();
}

/** Merged translation object for one locale. Throws on JSON errors and duplicate keys. */
function loadMerged(locale) {
    const merged = {};
    for (const file of listFiles(locale)) {
        const full = path.join(LOCALES_DIR, locale, file);
        let json;
        try {
            json = JSON.parse(fs.readFileSync(full, 'utf8'));
        } catch (error) {
            throw new Error(`${path.relative(process.cwd(), full)}: ${error.message}`);
        }
        deepMerge(merged, json, `${locale}/${file}`);
    }
    return merged;
}

function getKeysRecursively(obj, prefix = '') {
    let keys = [];
    for (const [key, value] of Object.entries(obj)) {
        const fullKey = prefix ? `${prefix}.${key}` : key;
        if (isObject(value)) keys = keys.concat(getKeysRecursively(value, fullKey));
        else keys.push(fullKey);
    }
    return keys;
}

module.exports = {LOCALES_DIR, REFERENCE_LOCALE, listLocales, listFiles, loadMerged, getKeysRecursively};
