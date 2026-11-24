#!/usr/bin/env node

/**
 * Validates src/locales/{lng}/*.json: every locale must have the same files and the same
 * merged key set as the reference locale (pl), with no empty values and no duplicate keys across files.
 * Plural suffixes (_zero/_one/_two/_few/_many/_other) are compared by base key, because
 * Polish/Russian need _one/_few/_many while English needs _one/_other.
 */

const {REFERENCE_LOCALE, listLocales, listFiles, loadMerged, getKeysRecursively} = require('./locales-lib.cjs');

const PLURAL_SUFFIX = /_(zero|one|two|few|many|other)$/;
const baseKeys = keys => [...new Set(keys.map(k => k.replace(PLURAL_SUFFIX, '')))].sort();

function main() {
    const locales = listLocales();
    if (!locales.includes(REFERENCE_LOCALE)) {
        console.error(`❌ Reference locale "${REFERENCE_LOCALE}" not found`);
        process.exit(1);
    }
    console.log(`📍 Locales: ${locales.join(', ')} (reference: ${REFERENCE_LOCALE})\n`);

    let hasErrors = false;
    const merged = {};
    for (const locale of locales) {
        try {
            merged[locale] = loadMerged(locale);
        } catch (error) {
            console.error(`❌ ${error.message}`);
            hasErrors = true;
        }
    }
    if (hasErrors) process.exit(1);

    const refFiles = listFiles(REFERENCE_LOCALE);
    const refKeys = baseKeys(getKeysRecursively(merged[REFERENCE_LOCALE]));
    console.log(`📋 ${REFERENCE_LOCALE}: ${refFiles.length} files, ${refKeys.length} keys\n`);

    for (const locale of locales) {
        if (locale === REFERENCE_LOCALE) continue;
        const files = listFiles(locale);
        const missingFiles = refFiles.filter(f => !files.includes(f));
        const extraFiles = files.filter(f => !refFiles.includes(f));
        const keys = baseKeys(getKeysRecursively(merged[locale]));
        const missing = refKeys.filter(k => !keys.includes(k));
        const extra = keys.filter(k => !refKeys.includes(k));

        console.log(`🔍 ${locale}: ${keys.length} keys`);
        if (missingFiles.length) console.log(`  ❌ missing files: ${missingFiles.join(', ')}`);
        if (extraFiles.length) console.log(`  ❌ extra files: ${extraFiles.join(', ')}`);
        if (missing.length) {
            console.log(`  ❌ missing keys (${missing.length}):`);
            missing.forEach(k => console.log(`    - ${k}`));
        }
        if (extra.length) {
            console.log(`  ⚠️  extra keys (${extra.length}):`);
            extra.forEach(k => console.log(`    + ${k}`));
        }
        if (missingFiles.length || extraFiles.length || missing.length || extra.length) hasErrors = true;
        else console.log('  ✅ matches reference');
    }

    console.log();
    for (const locale of locales) {
        const empty = [];
        (function walk(obj, prefix) {
            for (const [key, value] of Object.entries(obj)) {
                const full = prefix ? `${prefix}.${key}` : key;
                if (typeof value === 'object' && value !== null) walk(value, full);
                else if (typeof value !== 'string' || value.trim() === '') empty.push(full);
            }
        })(merged[locale], '');
        if (empty.length) {
            hasErrors = true;
            console.log(`❌ ${locale} - empty values (${empty.length}):`);
            empty.forEach(k => console.log(`  - ${k}`));
        } else {
            console.log(`✅ ${locale} - no empty values`);
        }
    }

    console.log();
    if (hasErrors) {
        console.log('❌ Translation validation failed.');
        process.exit(1);
    }
    console.log('✅ Translation validation passed.');
}

main();
