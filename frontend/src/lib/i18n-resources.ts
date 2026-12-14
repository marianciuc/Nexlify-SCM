import {SUPPORTED_LOCALES, type Locale} from '../types/generated-locale';

type Json = {[key: string]: Json | string};

/**
 * Per-workspace locale files (`src/locales/{lng}/{file}.json`, spec decision C-1).
 * Bundled statically (eager glob) — no runtime HTTP backend — and deep-merged into the
 * single `translation` namespace so key paths (`buyer.cart.title`) stay unchanged.
 */
const modules = import.meta.glob<Json>('../locales/*/*.json', {eager: true, import: 'default'});

const isObject = (value: unknown): value is Json =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

export function deepMerge(target: Json, source: Json): Json {
    for (const [key, value] of Object.entries(source)) {
        const existing = target[key];
        if (isObject(value) && isObject(existing)) {
            deepMerge(existing, value);
        } else if (isObject(value)) {
            target[key] = deepMerge({}, value);
        } else {
            target[key] = value;
        }
    }
    return target;
}

export function buildResources(): Record<Locale, {translation: Json}> {
    const resources = {} as Record<Locale, {translation: Json}>;
    for (const locale of SUPPORTED_LOCALES) {
        resources[locale] = {translation: {}};
    }
    const paths = Object.keys(modules).sort();
    for (const path of paths) {
        const match = /\/locales\/([^/]+)\/[^/]+\.json$/.exec(path);
        const locale = match?.[1] as Locale | undefined;
        if (!locale || !(locale in resources)) continue;
        deepMerge(resources[locale].translation, modules[path] ?? {});
    }
    return resources;
}
