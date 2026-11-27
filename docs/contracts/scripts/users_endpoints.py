#!/usr/bin/env python3
"""Endpoint inventory of a service without springdoc (today: users), generated from its @RestController classes.

Usage (from the repo root):
  python3 docs/contracts/scripts/users_endpoints.py > docs/contracts/openapi/users-endpoints.md
  python3 docs/contracts/scripts/users_endpoints.py --check   # exit 1 when the committed file is stale
Stdlib only; parses Spring MVC annotations with regexes (good enough for this codebase's controller style).
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SERVICE = "users"
SRC = ROOT / "backend" / SERVICE / "src" / "main" / "java"
OUT = ROOT / "docs" / "contracts" / "openapi" / f"{SERVICE}-endpoints.md"

MAPPING = re.compile(r"@(Get|Post|Put|Patch|Delete|Request)Mapping\b(\s*\((?:[^()]|\([^()]*\))*\))?")
STRING = re.compile(r'"((?:[^"\\]|\\.)*)"')


def strip_comments(src):
    src = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def javadoc_before(raw, name):
    """First sentence of the Javadoc right before the method `name(` (raw source, comments kept)."""
    m = re.search(r"/\*\*((?:(?!\*/).)*)\*/\s*(?:@[\w.]+(?:\((?:[^()]|\([^()]*\))*\))?\s*)*[\w<>?,\[\]. ]+\s+"
                  + re.escape(name) + r"\s*\(", raw, re.S)
    if not m:
        return ""
    text = " ".join(l.strip().lstrip("*").strip() for l in m.group(1).splitlines()).strip()
    text = re.sub(r"\{@(?:code|link)\s+([^}]*)\}", r"`\1`", text)
    return re.split(r"\.\s+(?=[A-Z])", text)[0].rstrip(".")


def constants(src):
    out = {}
    for m in re.finditer(r"static\s+final\s+String\s+(\w+)\s*=\s*((?:\"(?:[^\"\\]|\\.)*\"\s*\+?\s*)+);", src):
        out[m.group(1)] = "".join(STRING.findall(m.group(2)))
    return out


def balanced(text, start):
    """text[start] == '(' → index just after the matching ')' (string-aware)."""
    depth, i = 0, start
    while i < len(text):
        c = text[i]
        if c == '"':
            i += 1
            while text[i] != '"':
                i += 2 if text[i] == "\\" else 1
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return i


def strip_annotations(text):
    out, i = [], 0
    for m in re.finditer(r"@[\w.]+", text):
        if m.start() < i:
            continue
        out.append(text[i:m.start()])
        j = m.end()
        k = j
        while k < len(text) and text[k] == " ":
            k += 1
        i = balanced(text, k) if k < len(text) and text[k] == "(" else j
    out.append(text[i:])
    return "".join(out)


def preauth(text, consts):
    m = re.search(r"@PreAuthorize\s*\(", text)
    if not m:
        return None
    end = balanced(text, m.end() - 1)
    expr = text[m.end():end - 1].strip()
    lits = STRING.findall(expr)
    if lits and expr.startswith('"'):
        return "".join(lits)
    return consts.get(expr, expr)


def mapping_info(kind, args):
    paths, methods = [""], [kind.upper()] if kind != "Request" else []
    if args:
        inner = args.strip()[1:-1]
        vm = re.search(r"(?:value|path)\s*=\s*(\{[^}]*\}|\"[^\"]*\")", inner)
        target = vm.group(1) if vm else (inner if not re.search(r"\w+\s*=", inner) else "")
        found = STRING.findall(target)
        if found:
            paths = found
        methods += re.findall(r"RequestMethod\.(\w+)", inner)
    return paths, methods


def public_rules():
    sec = (SRC / "com/marianciuc/nexifly/users/config/SecurityConfig.java").read_text()
    rules = []
    for m in re.finditer(r"\.requestMatchers\(((?:[^()]|\([^()]*\))*)\)\.permitAll\(\)", sec):
        args = m.group(1)
        meth = re.search(r"HttpMethod\.(\w+)", args)
        for p in STRING.findall(args):
            rules.append((meth.group(1) if meth else None, p))
    return rules


def is_public(method, path, rules):
    for meth, pat in rules:
        if meth and meth != method:
            continue
        rx = "^" + re.escape(pat).replace(r"/\*\*", "(/.*)?") + "$"
        rx = re.sub(r"\\{[^}]*\\}", "[^/]+", rx)
        concrete = re.sub(r"\{[^}]+\}", "x", path)
        if re.match(rx, concrete):
            return True
    return False


def records(all_src):
    out = {}
    for m in re.finditer(r"record\s+(\w+)\s*\(((?:[^()]|\([^()]*\))*)\)", all_src):
        comps = []
        for c in re.split(r",(?![^<]*>)", strip_annotations(m.group(2))):
            c = c.strip()
            if c:
                parts = c.rsplit(None, 1)
                if len(parts) == 2:
                    comps.append(f"{parts[1]}: {parts[0]}")
        out.setdefault(m.group(1), comps)
    return out


def scan():
    rules = public_rules()
    files = sorted(SRC.rglob("*.java"))
    all_src = "\n".join(strip_comments(f.read_text()) for f in files)
    recs = records(all_src)
    rows = []
    for f in files:
        raw = f.read_text()
        src = strip_comments(raw)
        if "@RestController" not in src:
            continue
        consts = constants(src)
        cm = re.search(r"((?:@[\w.]+(?:\((?:[^()]|\([^()]*\))*\))?\s*)+)public\s+class\s+(\w+)", src)
        class_ann, cls = cm.group(1), cm.group(2)
        base_m = re.search(r"@RequestMapping\(\s*\"([^\"]*)\"", class_ann)
        base = base_m.group(1) if base_m else ""
        class_auth = preauth(class_ann, consts)
        body = src[cm.end():]
        for mm in re.finditer(r"((?:@[\w.]+(?:\s*\((?:[^()]|\([^()]*\))*\))?\s*)+)public\s+([\w<>?,\[\]. ]+?)\s+(\w+)\s*\(((?:[^()]|\([^()]*\))*)\)", body):
            anns, ret, name, params = mm.groups()
            mp = MAPPING.search(anns)
            if not mp:
                continue
            paths, methods = mapping_info(mp.group(1), mp.group(2))
            auth = preauth(anns, consts)
            status = re.search(r"@ResponseStatus\(\s*HttpStatus\.(\w+)", anns)
            req_body, pvars, qparams, headers = None, [], [], []
            for p in re.split(r",(?![^<(]*[>)])", params):
                p = p.strip()
                if not p:
                    continue
                typ_name = strip_annotations(p).strip().rsplit(None, 1)
                if len(typ_name) < 2:
                    continue
                typ, var = typ_name
                if "@RequestBody" in p:
                    req_body = typ
                elif "@PathVariable" in p:
                    pvars.append(f"{var}: {typ}")
                elif "@RequestParam" in p:
                    qn = STRING.findall(p)
                    opt = "required = false" in p or "defaultValue" in p
                    qparams.append(f"{qn[0] if qn else var}{'?' if opt else ''}: {typ}")
                elif "@RequestHeader" in p:
                    headers.append(STRING.findall(p)[0] if STRING.findall(p) else
                                   re.search(r"HttpHeaders\.(\w+)", p).group(1).replace("_", "-").title())
            for meth in methods:
                for sub in paths:
                    path = (base + sub) or "/"
                    eff = auth or class_auth
                    if eff is None:
                        eff = "public (permitAll)" if is_public(meth, path, rules) else "authenticated (SecurityConfig)"
                    elif is_public(meth, path, rules):
                        eff += " (path permitAll in SecurityConfig; enforced by @PreAuthorize)"
                    rows.append(dict(method=meth, path=path, cls=cls, handler=name, auth=eff, ret=ret.strip(),
                                     body=req_body, pvars=pvars, qparams=qparams, headers=headers,
                                     status=status.group(1) if status else None,
                                     doc=javadoc_before(raw, name), file=str(f.relative_to(ROOT))))
    return rows, recs


def render():
    rows, recs = scan()
    rows.sort(key=lambda r: (r["path"], r["method"]))
    o = []
    w = o.append
    w(f"# `{SERVICE}` — endpoint inventory (no springdoc)\n")
    w(f"> Generated from `backend/{SERVICE}/src/main/java` by `python3 docs/contracts/scripts/users_endpoints.py`; "
      "do not edit by hand. `users` has no `springdoc-openapi` dependency (its SecurityConfig permits `/v3/api-docs/**`, "
      "but the endpoint answers 404), so this file replaces a frozen OpenAPI spec. See `README.md`.\n")
    w(f"**{len(rows)} operations** in {len({r['cls'] for r in rows})} controllers. Base URL through the gateway: "
      "`http://localhost:8090` (direct: `:8081`). Errors: ProblemDetail, codes in `../error-codes.md` §1 and §3. "
      "`Idempotency-Key` is optional on POST/PUT/PATCH (commons `IdempotencyKeyFilter`).\n")
    w("Auth column: Spring Security SpEL from `@PreAuthorize` (method, else class); without it the rule comes from "
      "`SecurityConfig` (`permitAll` list, otherwise `/api/**` authenticated). Roles are Keycloak realm roles; "
      "`principal.hasCapability('X')` checks the company capability claim.\n")
    w("| Method | Path | Auth | Request | Response | Handler |\n|---|---|---|---|---|---|")
    for r in rows:
        req = []
        if r["pvars"]:
            req.append("path: " + ", ".join(r["pvars"]))
        if r["qparams"]:
            req.append("query: " + ", ".join(r["qparams"]))
        if r["headers"]:
            req.append("header: " + ", ".join(r["headers"]))
        if r["body"]:
            req.append(f"body: `{r['body']}`")
        ret = r["ret"]
        resp = f"`{ret}`" + (f" ({r['status']})" if r["status"] else "")
        w(f"| {r['method']} | `{r['path']}` | `{r['auth'].replace('|', '/')}` | {'; '.join(req) or '—'} | {resp} | "
          f"`{r['cls']}.{r['handler']}` |")
    w("\n## Request body types\n")
    w("Record components as declared (Bean Validation annotations omitted; see source for constraints).\n")
    w("| Type | Fields |\n|---|---|")
    for t in sorted({r["body"] for r in rows if r["body"]}):
        comps = recs.get(t.split(".")[-1])
        w(f"| `{t}` | {', '.join(f'`{c}`' for c in comps) if comps else '(not a record in this service)'} |")
    w("\n## Response types\n")
    w("| Type | Fields |\n|---|---|")
    seen = set()
    for r in rows:
        for t in re.findall(r"\b([A-Z]\w+)\b", r["ret"]):
            if t in seen or t in ("List", "Map", "String", "Boolean", "Void", "ResponseEntity", "Object", "UUID"):
                continue
            seen.add(t)
            comps = recs.get(t)
            w(f"| `{t}` | {', '.join(f'`{c}`' for c in comps) if comps else '(class, see source)'} |")
    w("\n## Handler notes (first Javadoc sentence)\n")
    for r in rows:
        if r["doc"]:
            w(f"- `{r['method']} {r['path']}` — {r['doc']}.")
    return "\n".join(o) + "\n"


if __name__ == "__main__":
    text = render()
    if "--check" in sys.argv:
        ok = OUT.exists() and OUT.read_text() == text
        print("users-endpoints.md is up to date" if ok else "users-endpoints.md is STALE: regenerate it")
        sys.exit(0 if ok else 1)
    sys.stdout.write(text)
