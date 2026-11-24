# Locales

`{lng}/{file}.json` for `pl` (primary, reference), `en`, `ru` (developers). One file per workspace
(`common`, `shell`, `auth`, `buyer`, `supplier`, `warehouse`, `logistics`, `driver`, `finance`, `admin`,
`company`) so parallel work does not touch the same file. `src/lib/i18n-resources.ts` bundles them
statically and deep-merges them into the single `translation` namespace — key paths stay global
(`buyer.cart.title`), so a top-level key must live in exactly one file (the scripts fail on duplicates).

- `pnpm validate:locale` — every locale must have the same files and keys as `pl`, no empty values.
- `pnpm generate:locale-types` — regenerates `src/types/generated-locale.ts` from `pl`.
- Copy and terminology: vault note 85 (sentence case, verb + object on buttons, glossary §3).

## Plurals

i18next picks the suffix from `Intl.PluralRules` of the active language; call `t('key', {count})`.

| lng | suffixes | example |
|---|---|---|
| pl | `_one`, `_few`, `_many` (+ `_other` for fractions) | 1 zamówienie · 2 zamówienia · 5 zamówień |
| ru | `_one`, `_few`, `_many` (+ `_other`) | 1 заказ · 2 заказа · 5 заказов |
| en | `_one`, `_other` | 1 order · 5 orders |

```json
// pl/buyer.json
"orders_one": "{{count}} zamówienie",
"orders_few": "{{count}} zamówienia",
"orders_many": "{{count}} zamówień",
"orders_other": "{{count}} zamówienia"
```

The validator compares plural keys by base name, so `en` may have only `_one/_other` while `pl` has
`_one/_few/_many/_other`. Numbers, money and dates are never formatted in JSON — use `src/lib/format.ts`.
