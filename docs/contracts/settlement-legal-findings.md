# Settlement legal findings (WS-4, Task 1)

Verified on 2026-12-07 against primary sources only (ISAP / Sejm ELI API, Dziennik Ustaw, Monitor Polski on
`eli.gov.pl`). NBP is used only as a cross-check. All URLs were opened in this session; access date for every
URL below is 2026-12-07. Quoted wording is Polish, commentary is English.

## Cash limit

Art. 19 ustawy z dnia 6 marca 2018 r. - Prawo przedsiębiorców, consolidated text announced in
**Dz.U. 2026 poz. 1484** (Obwieszczenie Marszałka Sejmu z dnia 3 listopada 2026 r., legal state as of
2026-10-28; previous consolidated text Dz.U. 2025 poz. 1480 is marked "wygaśnięcie aktu"):

> Art. 19. Dokonywanie lub przyjmowanie płatności związanych z wykonywaną działalnością gospodarczą następuje za
> pośrednictwem rachunku płatniczego przedsiębiorcy, w każdym przypadku gdy:
> 1) stroną transakcji, z której wynika płatność, jest inny przedsiębiorca oraz
> 2) jednorazowa wartość transakcji, bez względu na liczbę wynikających z niej płatności, przekracza 15 000 zł lub
> równowartość tej kwoty, przy czym transakcje w walutach obcych przelicza się na złote według średniego kursu walut
> obcych ogłaszanego przez Narodowy Bank Polski z ostatniego dnia roboczego poprzedzającego dzień dokonania transakcji.

- Threshold: **15 000 zł** (B2B, between entrepreneurs).
- "More than" is strict: the text says `przekracza` (exceeds). A transaction of exactly 15 000,00 zł may still be
  settled in cash; 15 000,01 zł must go through the payment account. The limit applies to the one-off value of the
  transaction regardless of the number of payments it is split into (`bez względu na liczbę wynikających z niej
  płatności`), foreign-currency transactions are converted at the NBP average rate of the last working day before
  the transaction.
- The planned reduction to 8 000 zł did **not** enter into force: art. 19 pkt 2 in the consolidated text of
  2026-11-03 (state 2026-10-28) still says 15 000 zł, and no later amending act touches art. 19 (the only act
  amending the Prawo przedsiębiorców after the consolidated text, Dz.U. 2026 poz. 1542 of 2026-11-23, in force from
  2027-01-01, adds art. 47 ust. 1c and does not change art. 19).
- Pending, not law: Sejm print 2806, poselski projekt ustawy o zmianie ustawy - Prawo przedsiębiorców oraz ustawy o
  podatku od towarów i usług, would raise the limit from 15 000 zł to 25 000 zł; process status on 2026-11-20:
  first reading held 2026-11-19, `passed: false`. The code must keep the limit configurable.

Sources:
- https://api.sejm.gov.pl/eli/acts/DU/2026/1484/text/T/D20261484L.pdf (consolidated text, art. 19 and the
  announcement's own wording)
- https://api.sejm.gov.pl/eli/acts/DU/2018/646 (act metadata, list of amending acts, consolidated texts)
- https://api.sejm.gov.pl/eli/acts/DU/2026/1542 and https://api.sejm.gov.pl/eli/acts/DU/2026/1542/text/O/D20261542.pdf
  (checked: amends art. 47 only)
- https://api.sejm.gov.pl/sejm/term10/processes/2806 (status of the 25 000 zł bill)

cash-limit: 15000.00

## Statutory interest in commercial transactions

Art. 4 pkt 3 ustawy z dnia 8 marca 2013 r. o przeciwdziałaniu nadmiernym opóźnieniom w transakcjach handlowych,
consolidated text **Dz.U. 2023 poz. 1790** (per ISAP, Dz.U. 2013 poz. 403: "akt posiada tekst jednolity", `inForce`;
last amending act in the list is Dz.U. 2023 poz. 852, so this text is the one in force today):

> 3) odsetki ustawowe za opóźnienie w transakcjach handlowych:
> a) w przypadku transakcji handlowych, w których dłużnikiem jest podmiot publiczny będący podmiotem leczniczym -
> odsetki w wysokości równej sumie stopy referencyjnej Narodowego Banku Polskiego i ośmiu punktów procentowych,
> b) w przypadku transakcji handlowych, w których dłużnikiem nie jest podmiot publiczny będący podmiotem leczniczym -
> odsetki w wysokości równej sumie stopy referencyjnej Narodowego Banku Polskiego i dziesięciu punktów procentowych;

So the rate for a normal debtor is NBP reference rate + 10 pp. The rate is announced per half-year by the minister
responsible for the economy under art. 11c of the act, in the form: `Na podstawie art. 11c ustawy ... ogłasza się, że
wysokość odsetek ustawowych za opóźnienie w transakcjach handlowych, od dnia 1 lipca 2026 r. do dnia 31 grudnia
2026 r., wynosi: 1) 11,75 % w stosunku rocznym - ... podmiot publiczny będący podmiotem leczniczym; 2) 13,75 % w
stosunku rocznym - ... dłużnikiem nie jest podmiot publiczny będący podmiotem leczniczym.`

`rate_pct` below is the rate under art. 4 pkt 3 lit. b (debtor is not a public medical entity), as printed in point 2
of each obwieszczenie. Each row was read from the text of the Monitor Polski PDF itself.

| valid_from | rate_pct | source |
| :-- | --: | :-- |
| 2024-01-01 | 15.75 | M.P. 2023 poz. 1465 (Min. Rozwoju i Technologii, 2023-12-22, period 2024-01-01 to 2024-06-30) - https://eli.gov.pl/eli/MP/2023/1465/ogl/pol/pdf |
| 2024-07-01 | 15.75 | M.P. 2024 poz. 546 (2024-06-27, period 2024-07-01 to 2024-12-31) - https://eli.gov.pl/eli/MP/2024/546/ogl/pol/pdf |
| 2025-01-01 | 15.75 | M.P. 2024 poz. 1106 (2024-12-19, period 2025-01-01 to 2025-06-30) - https://eli.gov.pl/api/acts/MP/2024/1106/text/O/M20241106.pdf |
| 2025-07-01 | 15.25 | M.P. 2025 poz. 602 (2025-06-20, period 2025-07-01 to 2025-12-31) - https://eli.gov.pl/eli/MP/2025/602/ogl/pol/pdf |
| 2026-01-01 | 14.00 | M.P. 2025 poz. 1257 (Min. Finansów i Gospodarki, 2025-12-11, period 2026-01-01 to 2026-06-30) - https://eli.gov.pl/eli/MP/2025/1257/ogl/pol/pdf |
| 2026-07-01 | 13.75 | M.P. 2026 poz. 642 (2026-06-22, period 2026-07-01 to 2026-12-31) - https://eli.gov.pl/eli/MP/2026/642/ogl/pol/pdf |

Public-medical-debtor rates from the same notices (not used, see "Not modelled"): 13.75, 13.75, 13.75, 13.25, 12.00,
11.75 (same order).

The rows are the six half-years from 2024-01-01 to the half-year containing today (2026-07-01); there is no gap.
The 2026-07-01 notice covers up to 2026-12-31; the notice for 2027-01-01 will be published around the end of
December 2026 and must be added then (Task 10 should not invent it).

Cross-check (NBP reference rate on the first day of the half-year + 10 pp; NBP archive
https://static.nbp.pl/dane/stopy/stopy_procentowe_archiwum.xml and current table
https://static.nbp.pl/dane/stopy/stopy_procentowe.xml, history: 5.75 from 2023-10-05, 5.25 from 2025-05-08, 5.00 from
2025-07-03, 4.75 from 2025-09-04, 4.50 from 2025-10-09, 4.25 from 2025-11-06, 4.00 from 2025-12-04, 3.75 from
2026-03-05):

| valid_from | NBP ref on that day | + 10 pp | obwieszczenie | match |
| :-- | --: | --: | --: | :-- |
| 2024-01-01 | 5.75 | 15.75 | 15.75 | yes |
| 2024-07-01 | 5.75 | 15.75 | 15.75 | yes |
| 2025-01-01 | 5.75 | 15.75 | 15.75 | yes |
| 2025-07-01 | 5.25 | 15.25 | 15.25 | yes |
| 2026-01-01 | 4.00 | 14.00 | 14.00 | yes |
| 2026-07-01 | 3.75 | 13.75 | 13.75 | yes |

No mismatches.

Ready to paste for Task 10:

```sql
INSERT INTO statutory_interest_rates (valid_from, rate_pct, source) VALUES
  ('2024-01-01', 15.75, 'M.P. 2023 poz. 1465'),
  ('2024-07-01', 15.75, 'M.P. 2024 poz. 546'),
  ('2025-01-01', 15.75, 'M.P. 2024 poz. 1106'),
  ('2025-07-01', 15.25, 'M.P. 2025 poz. 602'),
  ('2026-01-01', 14.00, 'M.P. 2025 poz. 1257'),
  ('2026-07-01', 13.75, 'M.P. 2026 poz. 642');
```

rates: verified 6 rows from 2024-01-01 to 2026-07-01

## Not modelled

- The lower rate for public medical debtors (art. 4 pkt 3 lit. a: NBP reference rate + 8 pp; second figure in each
  obwieszczenie), so the rate is always the +10 pp one.
- Rekompensata (the fixed compensation for recovery costs under the 2013 act; amounts not researched here).
- Noty odsetkowe (interest notes) as documents.
