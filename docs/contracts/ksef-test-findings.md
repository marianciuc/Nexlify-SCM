# KSeF 2.0 TEST — reconnaissance findings (WS-3 Task 1)

Proven on 2026-12-07 by the live probe `backend/billing/src/test/java/com/marianciuc/nexifly/billing/ksef/live/KsefLiveProbeTest.java`
(`./gradlew ksefLiveTest -Dksef.live=true -Dksef.auth=own`, evidence in `build/ksef-live/`), and offline by the unit tests
of `com.marianciuc.nexifly.billing.ksef` (`Fa3SamplesValidateTest`, `XadesSignerTest`, `SelfSignedCertificatesTest`,
`KsefCryptoTest`). Test data only: random checksum-valid NIPs, synthetic names. No token, key or certificate below.

Later tasks rely on this file; where it differs from the design spec §3, this file wins (it is what TEST actually did).

## Environment

| | |
| :-- | :-- |
| Base URL | `https://api-test.ksef.mf.gov.pl/v2` (OpenAPI `https://api-test.ksef.mf.gov.pl/docs/v2/openapi.json`) |
| API version seen | `2.11.0` (build `2.11.0-te-20261202.2`), OpenAPI title "KSeF API TE" |
| Date of the runs | 2026-12-07, 05:46–05:51 UTC, four runs, all green |
| Registration | none; a random NIP works as login context without `/testdata/subject` |
| Headers sent | `Accept: application/json`, `X-Error-Format: problem-details`, `Authorization: Bearer …`, JDK default User-Agent |
| Timings | every call answered in 40–560 ms; invoice final status on the 1st or 2nd poll (≈ 1–2 s) |

## Auth

**`auth: own`** — the own JDK XAdES signer and the BouncyCastle self-signed certificate were accepted on the first run.
The fallback client (`io.alapierre.ksef-sdk:ksef-client`) was not needed and is not a dependency; the probe's
`-Dksef.auth=sdk` branch is deliberately unimplemented.

Accepted certificate (TEST only; `SelfSignedCertificates.generate(nip, commonName)`):

- Subject, DER order: `CN={commonName}`, `2.5.4.97` (organizationIdentifier, UTF8String) `=VATPL-{nip}`,
  `O={commonName}`, `C=PL`. `X500Principal.getName()` prints it reversed:
  `C=PL,O=…,2.5.4.97=#0c10…,CN=…`. No givenName/surname (forbidden for a seal by the KSeF docs, `auth/podpis-xades.md`;
  `O` is listed there as required for a seal, so it is included).
- Self-signed (issuer = subject), RSA 2048, SHA256withRSA, 64-bit random serial, valid 730 days from now − 60 s.
- KSeF classifies it as `authenticationMethodInfo.code = "xades.qualified-seal"` ("Pieczęć kwalifikowana"),
  category `XadesSignature`. NIP in the certificate = context NIP → owner rights, no grants needed.

Accepted signature form (`XadesSigner.sign(xml, cert, key)`):

- Enveloped `ds:Signature` (prefix `ds`) appended as last child of `AuthTokenRequest`, `Id="Signature-{uuid}"`.
- `CanonicalizationMethod` = exclusive C14N `http://www.w3.org/2001/10/xml-exc-c14n#`;
  `SignatureMethod` = `http://www.w3.org/2001/04/xmldsig-more#rsa-sha256`.
- Reference 1: `URI=""`, transforms enveloped-signature + exclusive C14N, digest SHA-256 (`http://www.w3.org/2001/04/xmlenc#sha256`).
- Reference 2: `URI="#SignedProperties-{uuid}"`, `Type="http://uri.etsi.org/01903#SignedProperties"`, exclusive C14N, SHA-256.
- `ds:KeyInfo/X509Data/X509Certificate` (the JDK wraps Base64 at 76 chars with `&#13;` — accepted).
- `ds:Object/xades:QualifyingProperties` (`xmlns:xades="http://uri.etsi.org/01903/v1.3.2#"`, `Target="#Signature-{uuid}"`)
  `/SignedProperties/SignedSignatureProperties/{SigningTime (UTC, seconds), SigningCertificateV2/Cert/CertDigest
  (DigestMethod SHA-256, DigestValue = Base64 SHA-256 of the DER certificate)}` — no `IssuerSerialV2`.
- `AuthTokenRequest` namespace `http://ksef.mf.gov.pl/auth/token/2.0`, body:
  `Challenge`, `ContextIdentifier/Nip`, `SubjectIdentifierType=certificateSubject`. Sent as `Content-Type: application/xml`,
  without the `verifyCertificateChain` query parameter.

Token lifetimes (observed `validUntil`):

| Token | Lifetime |
| :-- | :-- |
| `authenticationToken` (from `/auth/xades-signature`) | 45 min |
| `accessToken` (from `/auth/token/redeem` and from `/auth/token/refresh`) | 15 min |
| `refreshToken` | 7 days; `/auth/token/refresh` returns **only** a new `accessToken`, the refresh token stays |
| challenge | 10 min (docs) |

`GET /auth/rev2/{ref}` answered `100 "Uwierzytelnianie w toku"` on the first poll in one run of four and `200` on the next
poll; in the other runs `200` at once — always poll. `/auth/token/redeem` works once per authentication.

## API shapes

Exact JSON field names of the flow (`*` = always present in the responses seen).

| Call | Request | Response |
| :-- | :-- | :-- |
| `GET /security/public-key-certificates` | — | `200` array of `{certificate* (Base64 DER), certificateId*, publicKeyId* (Base64, 44 chars), validFrom*, validTo*, usage* ["KsefTokenEncryption" \| "SymmetricKeyEncryption"]}`; use the entry whose `usage` contains `SymmetricKeyEncryption` |
| `POST /auth/challenge` | empty body | `200 {challenge*, timestamp*, timestampMs*, clientIp*}` — `clientIp` is the caller's public IP: never log it |
| `POST /auth/xades-signature` | signed XML | `202 {referenceNumber*, authenticationToken* {token*, validUntil*}}` |
| `GET /auth/rev2/{ref}` (Bearer authenticationToken) | — | `200 {startDate*, authenticationMethodInfo* {category {code, rawCode, displayName}, code, displayName}, status* {code, description, details?}, isTokenRedeemed?}` |
| `POST /auth/token/redeem` (Bearer authenticationToken) | empty | `200 {accessToken* {token, validUntil}, refreshToken* {token, validUntil}}` |
| `POST /auth/token/refresh` (Bearer refreshToken) | empty | `200 {accessToken* {token, validUntil}}` |
| `POST /sessions/online` | `{formCode {systemCode:"FA (3)", schemaVersion:"1-0E", value:"FA"}, encryption {encryptedSymmetricKey (Base64 RSA-OAEP-SHA256 of the 32-byte AES key), initializationVector (Base64, 16 bytes), publicKeyId (optional; sent)}}` | `201 {referenceNumber*, validUntil*}` — session valid 12 h |
| `POST /sessions/online/{ref}/invoices` | `{invoiceHash, invoiceSize, encryptedInvoiceHash, encryptedInvoiceSize, encryptedInvoiceContent}` (hashes Base64 SHA-256, sizes in bytes; optional `offlineMode`, `hashOfCorrectedInvoice` not sent) | `202 {referenceNumber*}` (the invoice reference, `…-EE-…`) |
| `GET /sessions/{ref}/invoices/{invoiceRef}` | — | `200 {ordinalNumber*, referenceNumber*, invoiceHash*, invoicingDate*, status* {code, description, details?, extensions?}, invoiceNumber?, ksefNumber?, acquisitionDate?, permanentStorageDate?, upoDownloadUrl?, upoDownloadUrlExpirationDate?, invoicingMode? ("Online")}` |
| `POST /sessions/online/{ref}/close` | empty | `204` |
| `GET /sessions/{ref}` | — | `200 {status* {code, description}, dateCreated*, dateUpdated*, validUntil, invoiceCount, successfulInvoiceCount, failedInvoiceCount?, upo? {pages [{referenceNumber, downloadUrl, downloadUrlExpirationDate}]}}` |
| `GET /sessions/{ref}/invoices` | — | `200 {invoices [same shape as the single status]}` |
| `GET /sessions/{ref}/invoices/failed` | — | `200 {invoices [...]}` with only the non-200 ones |
| `GET /sessions/{ref}/invoices/ksef/{ksefNumber}/upo` | — | `200 application/xml` (UPO) |
| `GET /sessions/{ref}/invoices/{invoiceRef}/upo` | — | `200 application/xml` (the same UPO) |
| `GET /invoices/ksef/{ksefNumber}` | — | `200 application/xml` — the stored invoice XML, no session needed |
| `GET /rate-limits` | — | `200 {onlineSession {perSecond, perMinute, perHour}, invoiceSend {…}, invoiceStatus {…}, …}` |

Error body with `X-Error-Format: problem-details` (`application/problem+json`), seen on a 400:
`{title, status, detail, instance, errors [{code, description, details []}], traceId, timestamp}`.

- `invoiceHash` in the status = our `KsefCrypto.sha256Base64(plain XML)` = `SkrotDokumentu` in the UPO; the QR code I uses
  the same SHA-256 in Base64URL (`KsefCrypto.sha256Base64Url`).
- KSeF number format observed: `{sellerNip}-{yyyyMMdd}-{12 hex}-{2 hex}`, 35 chars, e.g. `7262182980-20261207-2F9D2B000000-57`.
- AES-256-CBC with PKCS#7 (JDK `AES/CBC/PKCS5Padding`), one key + IV per session, reused for every invoice in it — accepted.

## Session

- **Invoice statuses can be polled after `close`: yes.** `GET /sessions/{ref}/invoices/{invoiceRef}` after `close`
  answers `200` with the same body plus `permanentStorageDate`. Plan decision 14 can close the session right after
  sending.
- The final invoice status arrived before `close` (≈ 1–2 s after sending); `upoDownloadUrl` (a pre-signed storage URL,
  valid 3 days) is already present in the status before `close`.
- Session status after `close`: `170 "Sesja interaktywna zamknięta"`, then `200 "Sesja interaktywna przetworzona
  pomyślnie"` with `upo.pages` within ≈ 1 s.
- Several invoices per session (up to 5 tried, one AES key/IV) — fine.

## Statuses

Observed (description texts verbatim):

| Where | Code | Description | Meaning for us |
| :-- | :-- | :-- | :-- |
| invoice | 150 | `Trwa przetwarzanie` | keep polling (100 = `Faktura przyjęta do dalszego przetwarzania` per OpenAPI, same treatment) |
| invoice | 200 | `Sukces` | `ACCEPTED`, `ksefNumber` set |
| invoice | 440 | `Duplikat faktury` | `details ["Duplikat faktury. Faktura o numerze KSeF: {n} została już prawidłowo przesłana do systemu w sesji: {s}"]`, **`extensions {originalSessionReferenceNumber, originalKsefNumber}`** — the numbers are inside `status.extensions`, not top-level |
| invoice | 450 | `Błąd weryfikacji semantyki dokumentu faktury` | an XSD-invalid FA(3) (missing `RodzajFaktury`) — `details` carries the .NET schema-validator message |
| session | 170 | `Sesja interaktywna zamknięta` | closed, UPO in preparation |
| session | 200 | `Sesja interaktywna przetworzona pomyślnie` | UPO pages available |
| auth | 100 | `Uwierzytelnianie w toku` | keep polling |
| auth | 200 | `Uwierzytelnianie zakończone sukcesem` | redeem |
| HTTP 400 | 21178 | `Nie znaleziono UPO dla podanych kryteriów` | UPO asked through a session that did not accept the invoice |

Documented but not seen (OpenAPI): invoice 405, 410, 415, 430 (`Błąd weryfikacji pliku faktury`), 435 (decryption),
500, 550 (`Operacja została anulowana przez system … Spróbuj ponownie` — retryable); auth 415 (no permissions),
425, 450 (token errors), 460 (certificate errors), 470, 480, 500, 550; session 415, 440 (cancelled, no invoices), 445.

Duplicate detection was proven by sending the byte-identical invoice again in a new session (same seller, number,
content). What KSeF keys duplicates on beyond that was not probed.

## UPO

- Endpoint that worked: `GET /sessions/{sessionRef}/invoices/ksef/{ksefNumber}/upo` → `200 application/xml`, ≈ 5.5 kB,
  root `Potwierdzenie` in `http://upo.schematy.mf.gov.pl/KSeF/v4-3`, signed by MF (enveloped XMLDSig); elements
  `NumerReferencyjnySesji`, `Uwierzytelnienie/{IdKontekstu/Nip, SkrotDokumentuUwierzytelniajacego}`,
  `NazwaStrukturyLogicznej` = `Schemat_FA(3)_v1-0E.xsd`, `KodFormularza`, `Dokument/{NipSprzedawcy, NumerKSeFDokumentu,
  NumerFaktury, DataWystawieniaFaktury, DataPrzeslaniaDokumentu, DataNadaniaNumeruKSeF, SkrotDokumentu, TrybWysylki}`.
  Times in `+01:00`. `GET /sessions/{sessionRef}/invoices/{invoiceRef}/upo` returns the same document.
- **A UPO cannot be fetched by KSeF number alone**: there is no session-less UPO endpoint, and asking through another
  session of the same context gives `400` / `21178`. The submission must store the session reference.
- **440 case: the UPO is fetchable** — `GET /sessions/{status.extensions.originalSessionReferenceNumber}/invoices/ksef/
  {status.extensions.originalKsefNumber}/upo` answered `200` (run 4). Plan decision 15's "UPO unavailable (duplikat)" is
  therefore not needed when the extensions are present.
- The invoice itself is downloadable without a session: `GET /invoices/ksef/{ksefNumber}` → `200 application/xml`.

## Rate limits

- No rate-limit headers on any 2xx/4xx response (only `content-type`); no `429` in four runs (≤ 42 calls each).
- `GET /rate-limits` (TEST, for the authenticated context): `onlineSession` 10/s, 30/min, 120/h; `onlineSessionClose`
  20/s, 60/min, 240/h; `invoiceSend` 10/s, 30/min, 180/h; `invoiceStatus` 30/s, 120/min, 1200/h; `sessionInvoiceList`
  10/s, 20/min, 200/h; `sessionMisc` (UPO etc.) 10/s, 120/min, 1200/h; `invoiceDownload` 8/s, 16/min, 64/h;
  `other` 10/s, 30/min, 120/h.
- OpenAPI: every endpoint documents `429` with a `Retry-After` header — honour it (plan decision 13).

## FA(3)

Proven by `Fa3SamplesValidateTest` (XSD, offline) and, beyond the brief, by KSeF TEST itself: all five samples
(`backend/billing/src/test/resources/ksef/fa3/samples/{vat,vat-brakid,zal,roz,kor}.xml`, with the run's NIPs, numbers and
dates substituted) were accepted with status `200` in runs 3 and 4 (ROZ referencing the run's accepted ZAL, KOR the
run's accepted VAT).

Required by the XSD for every kind (the XSD does not branch on `RodzajFaktury`):

- `Naglowek`: `KodFormularza kodSystemowy="FA (3)" wersjaSchemy="1-0E"` = `FA`, `WariantFormularza` = `3`,
  `DataWytworzeniaFa` (dateTime ≥ `2025-09-01T00:00:00Z`).
- `Podmiot1`: `DaneIdentyfikacyjne/{NIP, Nazwa}`, `Adres/{KodKraju, AdresL1}` (`AdresL2` optional).
- `Podmiot2`: `DaneIdentyfikacyjne` with a choice of `NIP` \| `KodUE`+`NrVatUE` \| `KodKraju?`+`NrID` \| `BrakID=1`,
  then optional `Nazwa`; `Adres` optional; **`JST` and `GV` required** (`2` = not applicable).
- `Fa`: `KodWaluty`, `P_1` (issue date), `P_2` (number), `P_15`, `Adnotacje`, `RodzajFaktury`.
- `Adnotacje` (all required): `P_16`, `P_17`, `P_18`, `P_18A` (1 = yes, 2 = no), `Zwolnienie` (`P_19N=1`, or `P_19=1`
  plus one of `P_19A` / `P_19B` / `P_19C` = basis of the exemption), `NoweSrodkiTransportu/P_22N=1`, `P_23` (2),
  `PMarzy/P_PMarzyN=1`.

Per kind (what the samples carry; the XSD makes these blocks optional, the law and KSeF semantics expect them):

| Kind | Elements |
| :-- | :-- |
| VAT | `FaWiersz*` (`NrWierszaFa`, `P_7`, `P_8A`, `P_8B`, `P_9A`, `P_11`, `P_12`), `P_13_x`/`P_14_x` per code, `Platnosc` |
| ZAL | `P_13_x`/`P_14_x` = advance net/VAT, `P_15` = advance received (gross), `P_6` = payment date if ≠ `P_1`; no `FaWiersz` — the order goes into `Zamowienie/{WartoscZamowienia (gross), ZamowienieWiersz*/(NrWierszaZam, P_7Z, P_8AZ, P_8BZ, P_9AZ, P_11NettoZ, P_11VatZ, P_12Z)}` (after `Platnosc`) |
| ROZ | `FakturaZaliczkowa*/NrKSeFFaZaliczkowej` (or `NrKSeFZN=1` + `NrFaZaliczkowej` for an advance outside KSeF), placed before `FaWiersz`; `FaWiersz` with the full delivered value; `P_13_x`/`P_14_x`/`P_15` = what remains due after the advances; **no `Rozliczenie` block** (the deduction is already in the totals: a block with `Odliczenia` would deduct the advance a second time) |
| KOR | after `RodzajFaktury`: `PrzyczynaKorekty?`, `TypKorekty?` (1/2/3; we use 2), `DaneFaKorygowanej+/(DataWystFaKorygowanej, NrFaKorygowanej, NrKSeF=1 + NrKSeFFaKorygowanej \| NrKSeFN=1)`; rows before/after as separate `FaWiersz` with own numbers, the "before" row flagged `StanPrzed=1`; `P_13_x`/`P_14_x`/`P_15` = differences (negative allowed) |

`P_12` code per rate and the summary fields (from the XSD enumeration `TStawkaPodatku` and the `P_13_x` annotations):

| Our rate | `P_12` | net field | VAT field |
| :-- | :-- | :-- | :-- |
| 23 | `23` | `P_13_1` | `P_14_1` |
| 8 | `8` | `P_13_2` | `P_14_2` |
| 5 | `5` | `P_13_3` | `P_14_3` |
| 0 (domestic) | `0 KR` | `P_13_6_1` | — |
| 0 intra-EU / export (not used) | `0 WDT` / `0 EX` | `P_13_6_2` / `P_13_6_3` | — |
| ZW | **`zw`** (lower case; `ZW` fails the XSD — `unknownRateCodeFailsValidation`) | `P_13_7` | — (needs `Zwolnienie/P_19` + basis) |
| NP | `np I` (outside Poland) / `np II` (art. 100 ust. 1 pkt 4) | `P_13_8` / `P_13_9` | — |
| reverse charge (not used) | `oo` | `P_13_10` | — |

`FormaPlatnosci` (`TFormaPlatnosci`): **przelew = `6`**, **gotówka = `1`**, **karta = `2`** (3 bon, 4 czek, 5 kredyt,
7 mobilna). Paid at issue: `Zaplacono=1` + `DataZaplaty`; due date: `TerminPlatnosci/Termin`.

**`P_15` of a ROZ is the amount due after advances** — annotation of `P_15`: "W przypadku faktur, o których mowa w
art. 106f ust. 3 ustawy – kwota pozostała do zapłaty". A settlement invoice therefore has `P_13_x`/`P_14_x`/`P_15` of the
amount due and **no `Rozliczenie`** (our `Fa3Builder` never writes one). Correction to the Task 1 text: `roz.xml`
(lines 1000.00 net / 23 %, advance 615.00 gross, `P_13_1` 500.00, `P_14_1` 115.00, `P_15` 615.00) carried a
`Rozliczenie/Odliczenia` of 615.00 as well, which deducts the advance twice (615.00 off an amount that is already
615.00 after the deduction); TEST accepted it because the XSD does not relate the two. The bundled sample no longer has
the block. Whether TEST accepts a ROZ without it and with 0.00 due: see "Recorded run" below.

Value types: amounts `TKwotowy` (≤ 2 decimals, sign allowed), unit price `P_9A` `TKwotowy2` (≤ 8 decimals), quantity
`P_8B` `TIlosci` (≤ 6 decimals), dates `TDataT` 2006-01-01…2050-01-01, KSeF number pattern `TNumerKSeF`.

**Validating with the JDK (binding for Task 9).** The XSD bounds some repetitions at 1 000–50 000 (`FaWiersz` 10 000,
`DaneFaKorygowanej` 50 000, …) inside optional multi-element sequences, so the JDK's Xerces expands them into a huge
DFA: with secure processing it refuses (`maxOccurLimit` 5 000), with the limit lifted it runs out of heap. Load the
schema with every `maxOccurs` of four or more digits read as `unbounded` (in memory, the bundled files stay untouched;
`Fa3SamplesValidateTest.loosened`), keep secure processing on, `ACCESS_EXTERNAL_SCHEMA` without `http`, and resolve
imports from the classpath only. The schema then compiles in < 1 s. No invoice we build reaches those bounds, and KSeF
checks the exact ones on receipt.

## Schemas

Bundled in `backend/billing/src/main/resources/ksef/fa3/`; the only change to the downloads is each `schemaLocation`
rewritten from the absolute `http://crd.gov.pl/…` URL to the local file name (`Fa3SamplesValidateTest` pins the bundled
checksums).

| File | Source URL | SHA-256 as downloaded | SHA-256 bundled |
| :-- | :-- | :-- | :-- |
| `schemat.xsd` | `http://crd.gov.pl/wzor/2025/06/25/13775/schemat.xsd` | `b646b6b525f51adf1bb2545f111fc8ca6e7aa6dd2f98948f1667d3695c06d958` | `f01430dbabf3f67646d4f72e84aef984759cd15a3fcd3a4069c25494496eae6d` |
| `StrukturyDanych_v10-0E.xsd` | `http://crd.gov.pl/xml/schematy/dziedzinowe/mf/2022/01/05/eD/DefinicjeTypy/StrukturyDanych_v10-0E.xsd` | `1137ce6e3c11c2b9ef3f05e4e72d6dcd6b4fa94908ea558f2ba15de0259bb2aa` | `cb08348374598e1e716e086c40d740390fb9e1bfa3aba1f4ec4cba0e1ef6d60f` |
| `ElementarneTypyDanych_v10-0E.xsd` | `http://crd.gov.pl/xml/schematy/dziedzinowe/mf/2022/01/05/eD/DefinicjeTypy/ElementarneTypyDanych_v10-0E.xsd` | `8a531cb181d3e298d11b28766655ae91fee2d7851440095932ffc82137ed2be1` | `8daf4d3771de200b26b697294cc906a2add3de9acfbbd97f4b1bd4fc0e5ecb2f` |
| `KodyKrajow_v10-0E.xsd` | `http://crd.gov.pl/xml/schematy/dziedzinowe/mf/2022/01/05/eD/DefinicjeTypy/KodyKrajow_v10-0E.xsd` | `1d41a1b3184188f2d20a51d3afde26204dda182ec5dacf018204dcc9870dc644` | same (no imports) |

Downloaded 2026-12-07. The UPO names the structure `Schemat_FA(3)_v1-0E.xsd`.

## Probe runs

All with `-Dksef.auth=own`, synthetic data, seller NIP = context NIP (random), buyer NIP random.

| Run (UTC) | Session | Invoice → KSeF number | UPO | Extra |
| :-- | :-- | :-- | :-- | :-- |
| 20261207-054617 | `20261207-SO-13D0E9A000-A5FAE3B1F0-28` | VAT `PROBE/20261207-054617` → `7262182980-20261207-2F9D2B000000-57`; KOR → `7262182980-20261207-2F9E3C400000-46` | retrieved (200, 5 487 B) | statuses after close: 200 |
| 20261207-054703 | `20261207-SO-13DBFC3000-801C476F30-10` (+ `20261207-SO-13DCFDB000-ECA6AA1706-19`) | VAT → `9304606369-20261207-2FB409000000-37`; KOR → `9304606369-20261207-2FB4AB000000-1A` | retrieved | duplicate → 440, invalid → 450, UPO via other session → 400/21178 |
| 20261207-054804 | `20261207-SO-13EB29A000-8014092526-BE` | VAT → `4934662071-20261207-2FD309000000-DE`; KOR → `…-2FD3AB000000-F3`; ZAL → `…-2FD43C400000-43`; ROZ → `…-2FD489000000-2E`; VAT BrakID → `…-2FD53C400000-3A` | retrieved | all five samples 200 |
| 20261207-055103 | `20261207-SO-1417228000-A5F6089B82-1A` | VAT `PROBE/20261207-055103` → `8945348541-20261207-302D2B000000-D3` (+ KOR, ZAL, ROZ, BrakID, all 200) | retrieved; session UPO page `20261207-EU-1418E04000-ECA4BB26EF-AF` | UPO of the 440 duplicate via `originalSessionReferenceNumber` → 200 |

## Recorded run (Task 16, 2026-12-07)

One session against `api-test.ksef.mf.gov.pl` with the production client (`HttpKsefGateway`, `Fa3Builder`, `Fa3Schema`),
random checksum-valid NIPs, synthetic names and addresses. Session `20261207-SO-316C25E000-80171C3E91-CD`, 14:23:43 to
14:24:01 UTC. Evidence: `KsefLiveRunTest` (`-Dksef.live=true`, task `ksefLiveTest`); the run file holds only numbers,
statuses and timestamps.

Recorded invoice (VAT): KSeF number `9682698591-20261207-6C4309000000-08`, UPO reference
`20261207-EU-31701FA000-8019239575-47` (UPO retrieved through the client, 200).

| Item | Result | Server answer |
| :-- | :-- | :-- |
| ROZ without `Rozliczenie`, due 615 (after ZAL 615) | VERIFIED | status 200 Sukces, `…-6C40BC400000-E0` |
| ROZ with 0.00 due (after ZAL 1230 fully settled) | VERIFIED | status 200 Sukces, `…-6C422B000000-EC` |
| ZAL, VAT | VERIFIED | 200 Sukces (`…-6C3FAB000000-32`, `…-6C4189000000-62`, `…-6C4309000000-08`) |
| KOR | VERIFIED | 200 Sukces, `…-6C442B000000-FD` |
| KOR_ZAL with P_15ZK 615 | VERIFIED | 200 Sukces, `…-6C4589000000-81` |
| KOR_ROZ | VERIFIED | 200 Sukces, `…-6C46AB000000-BF` |
| UPO with `Accept: application/json` | VERIFIED | 200, `application/xml` (the header is ignored) |
| UPO with `Accept: application/xml` | VERIFIED | 200, `application/xml` |
| UPO of an unknown KSeF number | VERIFIED | 400 `application/problem+json`, error 21178 |
| Unknown session on invoice status | VERIFIED | 400 `application/problem+json`, error 21173 |
| Bad bearer token | VERIFIED | 401 `application/json` (not problem+json), `title`, `status`, `detail`, `traceId`, no `errors` |
| Broken request body | VERIFIED | 500 `application/problem+json` (not 4xx), no `errors` |
| Send into a closed session | VERIFIED | 500 `application/problem+json` (not 4xx), no `errors` |

Error body shape: `title`, `status`, `detail`, `instance`, `traceId`, `timestamp`, and for validation-type errors an
`errors[]` list with `code`, `description`, `details[]`. The client must not treat a 500 from the send call as proof of a
KSeF outage for a malformed body or a closed session.

How the client handles it (WS-3 final fix round): a 500 answering the invoice send is the transient
`KSEF_SEND_SERVER_ERROR`; the job drops the session, opens a new one and sends the same stored document once more within
the same attempt; a 500 again backs off like any other 5xx (`KSEF_SERVER_ERROR` rules, give-up after 24 h as
`KSEF_UNREACHABLE`). A 404 on send (the API's documented answer for a closed or expired session, not seen on TEST) stays
`KSEF_SESSION_GONE` with the same re-open.

**Known gap:** a 500 for a malformed body is indistinguishable from a 500 for a closed session (neither carries
`errors`), so a malformed body would be re-sent once in a new session and then retried until the 24 h give-up instead of
being rejected at once. Our FA(3) documents are validated against the XSD before they are stored and sent, so a
malformed body is not expected; classifying 500 bodies is in the backlog.
