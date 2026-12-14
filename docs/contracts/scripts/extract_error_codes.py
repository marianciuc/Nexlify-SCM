#!/usr/bin/env python3
"""Extract every ProblemDetail `code` the backend can emit, straight from the Java sources.

Usage (from the repo root):
  python3 docs/contracts/scripts/extract_error_codes.py            # print a TSV inventory
  python3 docs/contracts/scripts/extract_error_codes.py --json     # JSON inventory
  python3 docs/contracts/scripts/extract_error_codes.py --check    # CI: every code found in code is documented
                                                                   # in docs/contracts/error-codes.md and vice versa
Stdlib only. Sources: backend/*/src/main/java.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
BACKEND = ROOT / "backend"
DOC = ROOT / "docs" / "contracts" / "error-codes.md"

FIELD_CODES = []
EXC_STATUS = {
    "ValidationException": 422,
    "ConflictException": 409,
    "NotFoundException": 404,
    "ForbiddenException": 403,
    "BadRequestException": 400,
}
HTTP = {
    "BAD_REQUEST": 400, "UNAUTHORIZED": 401, "FORBIDDEN": 403, "NOT_FOUND": 404, "CONFLICT": 409,
    "GONE": 410, "PAYLOAD_TOO_LARGE": 413, "CONTENT_TOO_LARGE": 413, "UNSUPPORTED_MEDIA_TYPE": 415,
    "UNPROCESSABLE_ENTITY": 422, "UNPROCESSABLE_CONTENT": 422, "LOCKED": 423, "PRECONDITION_FAILED": 412,
    "PRECONDITION_REQUIRED": 428, "TOO_MANY_REQUESTS": 429, "INTERNAL_SERVER_ERROR": 500, "BAD_GATEWAY": 502,
    "SERVICE_UNAVAILABLE": 503, "GATEWAY_TIMEOUT": 504, "PAYMENT_REQUIRED": 402, "METHOD_NOT_ALLOWED": 405,
    "NOT_ACCEPTABLE": 406, "REQUEST_TIMEOUT": 408, "TOO_EARLY": 425,
}
CODE_RE = re.compile(r"^[A-Z][A-Z0-9_]{2,}$")
CONST_RE = re.compile(r'(?:public|private|protected)?\s*static\s+final\s+String\s+(\w+)\s*=\s*"([^"]*)"\s*;')
NEW_RE = re.compile(r"\bnew\s+(ValidationException|ConflictException|NotFoundException|ForbiddenException|BadRequestException|DomainException)\s*\(")
# ProblemDetails.of(HttpStatus.X, "CODE", ...) / ProblemResponses.write(req, resp, HttpStatus.X, "CODE", ...)
PD_RE = re.compile(r"\b(?:ProblemDetails\.of|ProblemResponses\.write|GatewayProblems\.write|problem|unauthorized)\s*\(")


def strip_comments(src):
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            seg = src[i:(n if j < 0 else j + 2)]
            out.append("\n" * seg.count("\n"))
            i = n if j < 0 else j + 2
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            out.append(src[i:j + 3]); i = j + 3
        elif c == '"':
            j = i + 1
            while j < n and src[j] != '"':
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1]); i = j + 1
        elif c == "'":
            j = i + 1
            while j < n and src[j] != "'":
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1]); i = j + 1
        else:
            out.append(c); i += 1
    return "".join(out)


def split_args(src, start):
    """src[start] is just after '('. Return (list of top-level arg strings, end index)."""
    depth, i, cur, args = 0, start, [], []
    while i < len(src):
        c = src[i]
        if c == '"':
            j = i + 1
            while src[j] != '"':
                j += 2 if src[j] == "\\" else 1
            cur.append(src[i:j + 1]); i = j + 1; continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            if depth == 0:
                args.append("".join(cur).strip())
                return args, i
            depth -= 1
        elif c == "," and depth == 0:
            args.append("".join(cur).strip()); cur = []; i += 1; continue
        cur.append(c); i += 1
    return args, i


def literal(expr):
    """Concatenated string literal → text (non-literal parts become {…})."""
    parts = re.findall(r'"((?:[^"\\]|\\.)*)"|([^"+]+)', expr)
    out = []
    for lit, other in parts:
        if lit or (other == "" and lit == ""):
            out.append(lit)
        elif other.strip():
            out.append("{" + other.strip() + "}")
    return "".join(out).strip()


def service_of(path):
    return path.relative_to(BACKEND).parts[0]


def load_constants():
    consts = {}  # (service, Class.NAME) and (service, NAME) → value
    for f in BACKEND.glob("*/src/main/java/**/*.java"):
        svc = service_of(f)
        cls = f.stem
        for name, val in CONST_RE.findall(strip_comments(f.read_text())):
            consts[(svc, cls + "." + name)] = val
            consts.setdefault((svc, name), val)
            consts[("*", cls + "." + name)] = val
    return consts


def resolve(expr, svc, cls, consts):
    expr = expr.strip()
    if expr.startswith('"') and expr.endswith('"') and expr.count('"') == 2:
        return expr[1:-1]
    for key in ((svc, cls + "." + expr), (svc, expr), ("*", expr), ("platform-commons", expr)):
        if key in consts:
            return consts[key]
    m = re.match(r"(?:[\w.]*\.)?(ErrorCodes)\.(\w+)$", expr)
    if m and ("*", "ErrorCodes." + m.group(2)) in consts:
        return consts[("*", "ErrorCodes." + m.group(2))]
    return None


def enclosing_method(src, pos):
    head = src[:pos]
    ms = list(re.finditer(r"\n\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:public|private|protected|static|final|synchronized|\s)*"
                          r"[\w<>\[\],.? ]+\s+(\w+)\s*\([^;{]*\)\s*(?:throws [\w., ]+)?\s*\{", head))
    for m in reversed(ms):
        if m.group(1) not in ("if", "for", "while", "switch", "catch", "synchronized", "else", "try", "return", "new"):
            return m.group(1)
    return "?"


def scan():
    consts = load_constants()
    rows, dynamic = [], []
    for f in sorted(BACKEND.glob("*/src/main/java/**/*.java")):
        svc = service_of(f)
        cls = f.stem
        src = strip_comments(f.read_text())
        line_of = lambda p: src.count("\n", 0, p) + 1
        for m in NEW_RE.finditer(src):
            exc = m.group(1)
            args, _ = split_args(src, m.end())
            if exc == "DomainException":
                if len(args) < 2:
                    continue
                code_expr, st = args[0], args[1]
                sm = re.search(r"HttpStatus\.(\w+)", st)
                status = HTTP.get(sm.group(1)) if sm else None
                detail = args[2] if len(args) > 2 else ""
            elif exc == "NotFoundException" and len(args) == 1:
                code_expr, status, detail = "ErrorCodes.NOT_FOUND", 404, args[0]
            elif exc == "BadRequestException":
                if not args:
                    continue
                code_expr, status, detail = "ErrorCodes.VALIDATION_FAILED", 400, args[0]
            else:
                if not args:
                    continue
                code_expr, status = args[0], EXC_STATUS[exc]
                detail = args[1] if len(args) > 1 else ""
            code = resolve(code_expr, svc, cls, consts)
            rec = dict(code=code, status=status, service=svc, cls=cls, method=enclosing_method(src, m.start()),
                       exc=exc, file=str(f.relative_to(ROOT)), line=line_of(m.start()), detail=literal(detail),
                       expr=code_expr)
            (rows if code and CODE_RE.match(code) else dynamic).append(rec)
        for m in PD_RE.finditer(src):
            args, _ = split_args(src, m.end())
            for i, a in enumerate(args):
                sm = re.fullmatch(r"HttpStatus\.(\w+)", a.strip())
                if sm and i + 1 < len(args):
                    code = resolve(args[i + 1], svc, cls, consts)
                    rec = dict(code=code, status=HTTP.get(sm.group(1)), service=svc, cls=cls,
                               method=enclosing_method(src, m.start()), exc="ProblemDetail",
                               file=str(f.relative_to(ROOT)), line=line_of(m.start()),
                               detail=literal(args[i + 2]) if i + 2 < len(args) else "", expr=args[i + 1])
                    (rows if code and CODE_RE.match(code) else dynamic).append(rec)
                    break
            else:
                # unauthorized(exchange, "CODE", "detail") in the gateway
                if src[m.start():m.start() + 12] == "unauthorized" and len(args) >= 2:
                    code = resolve(args[1], svc, cls, consts)
                    if code and CODE_RE.match(code):
                        rows.append(dict(code=code, status=401, service=svc, cls=cls,
                                         method=enclosing_method(src, m.start()), exc="ProblemDetail",
                                         file=str(f.relative_to(ROOT)), line=line_of(m.start()),
                                         detail=literal(args[2]) if len(args) > 2 else "", expr=args[1]))
        sm = re.search(r"class\s+\w+\s+extends\s+(ValidationException|ConflictException|NotFoundException|ForbiddenException)", src)
        if sm:
            for m in re.finditer(r"\bsuper\s*\(", src):
                args, _ = split_args(src, m.end())
                code = resolve(args[0], svc, cls, consts) if args else None
                if code and CODE_RE.match(code):
                    rows.append(dict(code=code, status=EXC_STATUS[sm.group(1)], service=svc, cls=cls, method=cls,
                                     exc=sm.group(1) + " subclass", file=str(f.relative_to(ROOT)),
                                     line=line_of(m.start()), detail=literal(args[1]) if len(args) > 1 else "",
                                     expr=args[0]))
        for m in re.finditer(r'"code"\s*,\s*(\w+)\s*,', src):
            code = resolve(m.group(1), svc, cls, consts)
            st = re.search(r"ResponseEntity\.status\(HttpStatus\.(\w+)\)", src)
            if code and CODE_RE.match(code):
                rows.append(dict(code=code, status=HTTP.get(st.group(1)) if st else None, service=svc, cls=cls,
                                 method=enclosing_method(src, m.start()), exc="Map body (not ProblemDetail)",
                                 file=str(f.relative_to(ROOT)), line=line_of(m.start()), detail="", expr=m.group(1)))
        # Spring ProblemDetail built by hand: ProblemDetail.forStatus[AndDetail](HttpStatus.X, …) + setProperty("code", C)
        for m in re.finditer(r'\.setProperty\(\s*"code"\s*,\s*(\w+)\s*\)', src):
            code = resolve(m.group(1), svc, cls, consts)
            st = list(re.finditer(r"forStatus(?:AndDetail)?\(\s*HttpStatus\.(\w+)", src[:m.start()]))
            if code and CODE_RE.match(code) and st:
                dm = re.search(r"forStatusAndDetail\(\s*HttpStatus\.\w+\s*,\s*([^)]+)\)", src[st[-1].start():m.start()])
                rows.append(dict(code=code, status=HTTP.get(st[-1].group(1)), service=svc, cls=cls,
                                 method=enclosing_method(src, m.start()), exc="ProblemDetail",
                                 file=str(f.relative_to(ROOT)), line=line_of(m.start()),
                                 detail=resolve(dm.group(1), svc, cls, consts) or literal(dm.group(1)) if dm else "",
                                 expr=m.group(1)))
        for m in re.finditer(r"\bnew\s+FieldViolation\s*\(", src):
            args, _ = split_args(src, m.end())
            code = resolve(args[1], svc, cls, consts) if len(args) > 1 else None
            if code and CODE_RE.match(code):
                FIELD_CODES.append(dict(code=code, service=svc, cls=cls, method=enclosing_method(src, m.start()),
                                        field=literal(args[0]), file=str(f.relative_to(ROOT)),
                                        line=line_of(m.start()), detail=literal(args[2]) if len(args) > 2 else ""))
    rows2, still_dynamic = expand_helpers(dynamic, consts)
    seen = set()
    rows = [r for r in rows if not ((r["code"], r["file"], r["line"]) in seen or seen.add((r["code"], r["file"], r["line"])))]
    # literal alternatives of a ternary code expression (resolved directly in the constructor)
    for d in list(still_dynamic):
        lits = re.findall(r'"([A-Z][A-Z0-9_]+)"', d["expr"])
        if "?" in d["expr"] and lits:
            still_dynamic.remove(d)
            rows2 += [dict(d, code=c) for c in lits]
    out = []
    for r in rows + rows2:
        k = (r["code"], r["file"], r["line"])
        if k not in seen or r in rows:
            seen.add(k)
            out.append(r)
    return out, still_dynamic


def method_params(src, name):
    m = re.search(r"\b" + re.escape(name) + r"\s*\(([^)]*)\)\s*(?:throws [\w., ]+)?\s*\{", src)
    if not m:
        return None, False
    params = [p.strip().split()[-1] for p in m.group(1).split(",") if p.strip()]
    head = src[max(0, src.rfind("\n", 0, m.start())):m.start()]
    return params, "private" in head


def expand_helpers(dynamic, consts):
    """Helper factories such as OrderErrors.conflict(code, detail): resolve the code at every call site."""
    rows, left = [], []
    for d in dynamic:
        f = ROOT / d["file"]
        src = strip_comments(f.read_text())
        params, private = method_params(src, d["method"])
        if not params or d["expr"] not in params:
            left.append(d)
            continue
        ci = params.index(d["expr"])
        si = params.index("status") if "status" in params else None
        files = [f] if private else sorted((BACKEND / d["service"]).glob("src/main/java/**/*.java"))
        qual = r"(?:\b" + re.escape(d["cls"]) + r"\.)" + ("?" if True else "")
        call = re.compile(qual + r"\b" + re.escape(d["method"]) + r"\s*\(")
        hits = 0
        for g in files:
            gsrc = strip_comments(g.read_text())
            if g != f and d["cls"] + "." + d["method"] not in gsrc and "import static" not in gsrc:
                continue
            for m in call.finditer(gsrc):
                pre = gsrc[max(0, m.start() - 40):m.start()]
                if re.search(r"(static|private|public|protected)\s+[\w<>]+\s+$", pre):
                    continue  # the declaration itself
                if g != f and not gsrc[max(0, m.start() - 1):m.start() + len(d["cls"]) + 1].lstrip(" .(!").startswith(d["cls"]):
                    if d["cls"] + "." + d["method"] not in gsrc[m.start() - len(d["cls"]) - 1:m.end()]:
                        continue
                args, _ = split_args(gsrc, m.end())
                if len(args) <= ci:
                    continue
                code = resolve(args[ci], service_of(g), g.stem, consts)
                status = d["status"]
                if si is not None and len(args) > si:
                    sm = re.search(r"HttpStatus\.(\w+)", args[si])
                    status = HTTP.get(sm.group(1)) if sm else None
                di = ci + 1 if ci + 1 < len(args) and (si is None or si != ci + 1) else ci + 2
                rec = dict(code=code, status=status, service=service_of(g), cls=g.stem,
                           method=enclosing_method(gsrc, m.start()), exc=d["exc"] + " via " + d["cls"] + "." + d["method"],
                           file=str(g.relative_to(ROOT)), line=gsrc.count("\n", 0, m.start()) + 1,
                           detail=literal(args[di]) if di < len(args) else "", expr=args[ci])
                hits += 1
                if not code and "?" in args[ci]:
                    for lit in re.findall(r'"([A-Z][A-Z0-9_]+)"', args[ci]):
                        rows.append(dict(rec, code=lit))
                    continue
                (rows if code and CODE_RE.match(code) else left).append(rec)
        if not hits:
            left.append(d)
    return rows, left


def documented_codes():
    if not DOC.exists():
        return set()
    return set(re.findall(r"^\|\s*`([A-Z][A-Z0-9_]+)`\s*\|", DOC.read_text(), re.M))


def main():
    rows, dynamic = scan()
    if "--json" in sys.argv:
        json.dump({"codes": rows, "dynamic": dynamic}, sys.stdout, indent=1, ensure_ascii=False)
        return 0
    if "--markdown" in sys.argv:
        sys.stdout.write(render_markdown(rows, dynamic))
        return 0
    if "--check" in sys.argv:
        found = {r["code"] for r in rows}
        doc = documented_codes()
        missing, stale = sorted(found - doc), sorted(doc - found - EXTRA_DOCUMENTED)
        for c in missing:
            ex = next(r for r in rows if r["code"] == c)
            print(f"UNDOCUMENTED {c} ({ex['file']}:{ex['line']})")
        for c in stale:
            print(f"STALE (documented, not found in code) {c}")
        print(f"codes in code: {len(found)}  documented: {len(doc)}  call sites: {len(rows)}  "
              f"unresolved call sites: {len(dynamic)}")
        multi = {}
        for r in rows:
            multi.setdefault(r["code"], set()).add(r["status"])
        multi = {c: st for c, st in multi.items() if len(st) > 1}
        for c, st in sorted(multi.items()):
            print(f"MULTI-STATUS {c}: {sorted(st, key=str)}")
        return 1 if missing or stale or multi else 0
    for r in rows:
        print("\t".join(str(r[k]) for k in ("code", "status", "service", "cls", "method", "exc", "line", "detail")))
    for r in dynamic:
        print("DYNAMIC\t" + "\t".join(str(r[k]) for k in ("expr", "status", "service", "cls", "method", "line", "file")),
              file=sys.stderr)
    return 0


GENERIC = [
    # code, status, emitted by, meaning / when
    ("VALIDATION_FAILED", "400", "ProblemDetailAdvice.handleMethodArgumentNotValid / handleHandlerMethodValidationException, "
     "ConstraintViolationProblemAdvice, IdempotencyKeyFilter, ErrorCodes.forStatus(400)",
     "Bean Validation failed on the request body or parameters (`errors[]` lists `field`, constraint `code`, "
     "`message`); also an over-long `Idempotency-Key`, and any other Spring MVC 400 (unreadable JSON, type mismatch, "
     "missing parameter) via `handleExceptionInternal` → `ProblemDetails.enrich`; services throw it as "
     "`BadRequestException` (400) for malformed parameters/fields (dates, decimals, enum values). Always 400 "
     "(note 05 §7.1); a business rule uses a domain code with 422."),
    ("UNAUTHENTICATED", "401", "ProblemAuthenticationEntryPoint (resource server, ADR-005); notification SecurityConfig",
     "Bearer JWT missing, malformed, expired, wrongly signed or from another issuer. Sends `WWW-Authenticate: Bearer`."),
    ("AUTH_REQUIRED", "401", "SecurityProblemAdvice, TenantContext.require / requireCompanyId, ErrorCodes.forStatus(401)",
     "`@PreAuthorize` denied an anonymous caller, an `AuthenticationException` reached a controller, or the request has "
     "no identity / no `company_id` claim where a tenant is required."),
    ("FORBIDDEN_ROLE", "403", "SecurityProblemAdvice.handleAccessDenied, ErrorCodes.forStatus(403)",
     "Authenticated caller lacks the role required by `@PreAuthorize` (or a Spring 403 without a code)."),
    ("FORBIDDEN_CAPABILITY", "403", "TenantGuard.requireCapability (and services, see tables)",
     "The caller's company lacks a capability (`BUY`, `SELL`, `CARRY`, `PLATFORM`)."),
    ("NOT_FOUND", "404", "NotFoundException(detail), TenantGuard.require*, ErrorCodes.forStatus(404)",
     "Resource absent **or owned by another tenant** (IDOR → 404, never 403); also no handler for the path."),
    ("IDEMPOTENCY_IN_PROGRESS", "409", "IdempotencyKeyFilter.answerExisting",
     "A request with the same `Idempotency-Key` is still being processed."),
    ("CONCURRENT_UPDATE", "409", "OptimisticLockProblemAdvice (HIGHEST+1)",
     "Lost optimistic-lock race: `OptimisticLockingFailureException` / JPA `ObjectOptimisticLockingFailureException` "
     "(`@Version`). The request was valid, another one changed the resource first; reload and retry. orders answers "
     "with its own `ORDER_CONCURRENT_UPDATE` (note 08 I5)."),
    ("IDEMPOTENCY_KEY_REUSED", "422", "IdempotencyKeyFilter.answerExisting",
     "`Idempotency-Key` reused with a different request body (SHA-256 mismatch). Completed responses are replayed "
     "with `Idempotency-Replayed: true`."),
    ("RATE_LIMITED", "429", "Gateway RateLimitGlobalFilter; ErrorCodes.forStatus(429)",
     "Edge rate limit exceeded (vault 31 §4, T-SEC-06): Redis token bucket per user (session) or, unauthenticated, "
     "per client IP; 20 req/s burst 40, imports 5 req/min (env `GATEWAY_RATE_LIMIT_*`; profile `local` is generous). "
     "Sends `Retry-After` (seconds) and `X-RateLimit-*`."),
    ("INTERNAL_ERROR", "500", "FallbackProblemAdvice, ErrorCodes.forStatus(500)",
     "Unhandled exception (incl. `IllegalStateException`/`IllegalArgumentException` thrown in request paths). "
     "Message is not leaked: `detail = \"Unexpected error\"`."),
    ("DEPENDENCY_UNAVAILABLE", "503", "Gateway FallbackController (circuit breaker open), ErrorCodes.forStatus(503), "
     "orders InventoryOfferCatalog",
     "A dependency is unavailable (note 05 §7.1: CircuitBreaker open); any 503 ProblemDetail without its own code."),
]

SERVICE_ORDER = ["platform-commons", "Gateway", "users", "orders", "inventory", "logistic", "billing", "rfq",
                 "integration", "notification", "analytics"]


def esc(t):
    return t.replace("|", "\\|").replace("\n", " ")


def render_markdown(rows, dynamic):
    from collections import OrderedDict
    out = []
    w = out.append
    codes = sorted({r["code"] for r in rows} | EXTRA_DOCUMENTED)
    w("# Error codes (ProblemDetail `code`) — catalogue\n")
    w("> Generated from the Java sources by `python3 docs/contracts/scripts/extract_error_codes.py --markdown` "
      "(do not edit the tables by hand; regenerate). CI check: `--check` fails when a code in `backend/*/src/main` is "
      "missing here or a documented code no longer exists. Source of truth: vault note 05 §7.1, "
      "`platform-commons` `ErrorCodes`, service error factories (`OrderErrors`, `LogisticsErrors`, rfq `Errors`, "
      "`BillingErrors`, …).\n")
    w(f"**Totals:** {len(codes)} distinct codes, {len(rows)} throw sites, "
      f"{len(GENERIC)} generic (platform-commons) codes, {len({f['code'] for f in FIELD_CODES})} field-level "
      f"`errors[].code` values.\n")
    w("## 0. Response shape and precedence\n")
    w("Every error body is RFC 9457 `application/problem+json` built by `ProblemDetails.of`: "
      "`{type, title, status, detail, instance, code, errors[{field, code, message}], correlationId}`. "
      "`correlationId` = `X-Correlation-Id` of the request. The frontend branches on `code` only.\n")
    w("| Order | Component (platform-commons unless noted) | Handles |\n|---|---|---|")
    w("| HIGHEST | `ProblemDetailAdvice` | `DomainException` and subclasses → `status`/`code`/`detail`/`errors` of the exception; Bean Validation → 400 `VALIDATION_FAILED`; every other Spring MVC error gets `code = ErrorCodes.forStatus(status)` |")
    w("| HIGHEST (orders) | `OrderConcurrencyProblemAdvice` (orders) | `OptimisticLockingFailureException` → 409 `ORDER_CONCURRENT_UPDATE` |")
    w("| HIGHEST+1 | `SecurityProblemAdvice`, `ConstraintViolationProblemAdvice`, `OptimisticLockProblemAdvice` | `AccessDeniedException`/`AuthenticationException` → 401 `AUTH_REQUIRED` / 403 `FORBIDDEN_ROLE`; `ConstraintViolationException` → 400 `VALIDATION_FAILED`; `OptimisticLockingFailureException` → 409 `CONCURRENT_UPDATE` |")
    w("| default | service advices: logistic `LogisticsProblemAdvice`, orders `CheckoutController.quoteChanged` | 422 `CONSTRAINT_VIOLATION` (+`violation`), 409 `DELIVERY_QUOTE_CHANGED` (+`changes[]`) |")
    w("| LOWEST | `FallbackProblemAdvice` | anything else → 500 `INTERNAL_ERROR` |")
    w("| filter | `ProblemAuthenticationEntryPoint`, `IdempotencyKeyFilter` (via `ProblemResponses.write`) | 401 `UNAUTHENTICATED`; idempotency codes — written before the DispatcherServlet |")
    w("| gateway | `OpaqueTokenGlobalFilter`, `RateLimitGlobalFilter`, `FallbackController` (Gateway, `application/problem+json` with `correlationId`) | `AUTH_*` before routing; 429 `RATE_LIMITED` (+`Retry-After`); 503 `DEPENDENCY_UNAVAILABLE` circuit-breaker fallback |\n")
    w("One code = one HTTP status (checked by `--check`). Exception → status: `BadRequestException` 400 "
      "(`VALIDATION_FAILED`), `ValidationException` 422, `ConflictException` 409, `NotFoundException` 404, "
      "`ForbiddenException` 403, `DomainException(code, status, …)` explicit. Status-derived code for a ProblemDetail "
      "without one: `ErrorCodes.forStatus` — 400/401/403/404/429/500/503 as below, any other status → `HTTP_<status>` "
      "(e.g. `HTTP_405`, `HTTP_415`, `HTTP_406`).\n")
    w("## 1. Generic codes (platform-commons `ErrorCodes`)\n")
    w("| Code | HTTP | Emitted by | Meaning / when |\n|---|---|---|---|")
    generic = {g[0] for g in GENERIC}
    for c, st, by, mean in GENERIC:
        w(f"| `{c}` | {st} | {esc(by)} | {esc(mean)} |")
    w("")
    by_svc = OrderedDict((s, []) for s in SERVICE_ORDER)
    for r in rows:
        by_svc.setdefault(r["service"], []).append(r)
    n = 2
    for svc, rs in by_svc.items():
        rs = [r for r in rs if not (svc == "platform-commons" and r["code"] in generic)]
        if not rs:
            continue
        grouped = OrderedDict()
        for r in sorted(rs, key=lambda r: r["code"]):
            grouped.setdefault(r["code"], []).append(r)
        w(f"## {n}. {svc} ({len(grouped)} codes)\n")
        n += 1
        w("| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |\n|---|---|---|---|")
        for c, items in grouped.items():
            sts = ", ".join(sorted({str(i["status"]) for i in items}))
            sites = sorted({f"{i['cls']}.{i['method']}" for i in items})
            excs = sorted({i["exc"] for i in items})
            site = ", ".join(f"`{x}`" for x in sites[:6]) + (f" (+{len(sites) - 6})" if len(sites) > 6 else "")
            details = []
            for i in items:
                d = i["detail"].strip()
                if d and d not in details:
                    details.append(d)
            dtext = "; ".join(f"“{d}”" for d in details[:4]) + (" …" if len(details) > 4 else "")
            w(f"| `{c}` | {sts} | {site} — {', '.join(excs)} | {esc(dtext) or '—'} |")
        w("")
    w(f"## {n}. Field-level codes in `errors[].code`\n")
    n += 1
    w("Besides Bean Validation constraint names (`NotNull`, `NotBlank`, `Size`, `Pattern`, `Positive`, …), the "
      "following codes are put into `errors[]` explicitly (`new FieldViolation(field, code, message)`).\n")
    w("| Service | errors[].code | field | Raised in |\n|---|---|---|---|")
    fg = OrderedDict()
    for f in sorted(FIELD_CODES, key=lambda f: (SERVICE_ORDER.index(f["service"]) if f["service"] in SERVICE_ORDER else 99, f["code"])):
        fg.setdefault((f["service"], f["code"]), []).append(f)
    for (svc, c), items in fg.items():
        fields = ", ".join(sorted({f"`{i['field']}`" for i in items if i["field"]}))
        sites = ", ".join(sorted({f"`{i['cls']}.{i['method']}`" for i in items}))
        w(f"| {svc} | `{c}` | {fields or '—'} | {sites} |")
    w("")
    w(f"## {n}. Not covered by a static code / notes\n")
    w("- Rate limiting: Gateway `RateLimitGlobalFilter` (order HIGHEST+10, after the opaque-token filter) uses Spring "
      "Cloud Gateway's `RedisRateLimiter` on every `/api/**` route; the built-in `RequestRateLimiter` route filter is "
      "not used because it answers 429 with an empty body. Redis errors fail open.")
    w("- `billing` `CompanyProfileUnavailableException` and `integration` `RegistryUnavailableException` are not "
      "`DomainException`s on purpose: they are retried by the Kafka error handler / turned into `UNAVAILABLE` registry "
      "results; only Kafka handlers and jobs reach them (no HTTP path), so they have no HTTP code.")
    w("- `integration` `HttpDomainGateway` reads `code` (or `errorCode`/`title`) from a downstream ProblemDetail; such "
      "codes belong to the callee and are listed under it.")
    for d in dynamic:
        w(f"- Non-literal code expression `{esc(d['expr'])}` in `{d['cls']}.{d['method']}` "
          f"({d['file']}:{d['line']}) — "
          + ("resolves to `DELIVERY_QUOTE_CHANGED` (re-rendered with `changes[]`)." if "getCode" in d["expr"]
             else "helper without call sites (unused)." if d["cls"] == "Errors" else "see source."))
    w("")
    w("## Regenerate / check\n")
    w("```bash\npython3 docs/contracts/scripts/extract_error_codes.py --markdown > docs/contracts/error-codes.md\n"
      "python3 docs/contracts/scripts/extract_error_codes.py --check   # exit 1 on drift\n```")
    return "\n".join(out) + "\n"


# Codes documented in error-codes.md that are not emitted through a constructor/builder the scanner sees
# (status-derived codes from ErrorCodes.forStatus, codes built through helper methods). Keep in sync with the doc.
EXTRA_DOCUMENTED = {"RATE_LIMITED", "DEPENDENCY_UNAVAILABLE"}

if __name__ == "__main__":
    sys.exit(main())
