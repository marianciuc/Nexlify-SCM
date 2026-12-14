#!/usr/bin/env python3
"""Validates the Kafka event JSON Schemas in this folder (python3 stdlib only).

Structural checks for every *.schema.json:
  - parses as JSON; `$schema` is JSON Schema 2020-12; `$id` present and unique
  - every `$ref` resolves (local `#/...` and cross-file `other.schema.json#/...`)
  - every `required` entry exists in the sibling `properties`
  - every `type` is a JSON Schema type name; `enum` non-empty; keywords known
Instance checks:
  - every schema `examples[]` instance validates against its schema (subset validator: type, enum, const,
    properties, required, items, $ref, allOf, anyOf, if/then, pattern, minLength, minimum)
  - mutation test: removing a required payload field from each example must make it fail
  - optional: `--instances FILE.jsonl` validates real envelopes (one JSON per line, e.g. an outbox_events.payload
    dump) against the schema of the topic they belong to (`{"topic": ..., "envelope": {...}}` or a bare envelope
    + `--topic NAME`)

Exit code 0 = all good, 1 = failures (listed).
"""
import argparse
import copy
import glob
import json
import os
import re
import sys

DRAFT = "https://json-schema.org/draft/2020-12/schema"
TYPES = {"string", "number", "integer", "boolean", "object", "array", "null"}
KNOWN = {"$schema", "$id", "$ref", "$defs", "title", "description", "type", "properties", "required", "items",
         "enum", "const", "allOf", "anyOf", "oneOf", "if", "then", "else", "pattern", "format", "minLength",
         "minimum", "examples", "additionalProperties"}
HERE = os.path.dirname(os.path.abspath(__file__))

errors = []


def err(msg):
    errors.append(msg)


def load_all(folder):
    docs = {}
    for path in sorted(glob.glob(os.path.join(folder, "*.schema.json"))):
        name = os.path.basename(path)
        try:
            with open(path, encoding="utf-8") as f:
                docs[name] = json.load(f)
        except json.JSONDecodeError as e:
            err(f"{name}: invalid JSON: {e}")
    return docs


def pointer(doc, frag):
    node = doc
    if frag in ("", "/"):
        return node
    for part in frag.lstrip("/").split("/"):
        part = part.replace("~1", "/").replace("~0", "~")
        if not isinstance(node, dict) or part not in node:
            raise KeyError(frag)
        node = node[part]
    return node


def resolve(ref, current, docs):
    """Returns (file name, schema node) for a $ref relative to file `current`."""
    file_part, _, frag = ref.partition("#")
    target = current if file_part == "" else os.path.basename(file_part)
    if target not in docs:
        raise KeyError(ref)
    return target, pointer(docs[target], frag)


def walk(node, name, path, docs):
    if isinstance(node, dict):
        is_schema_map = path.endswith("/properties") or path.endswith("/$defs")
        if not is_schema_map:
            for k in node:
                if k not in KNOWN:
                    err(f"{name}{path}: unknown keyword '{k}'")
            if "$ref" in node:
                try:
                    resolve(node["$ref"], name, docs)
                except KeyError:
                    err(f"{name}{path}: unresolved $ref {node['$ref']}")
            if "type" in node:
                ts = node["type"] if isinstance(node["type"], list) else [node["type"]]
                for t in ts:
                    if t not in TYPES:
                        err(f"{name}{path}: invalid type '{t}'")
            if "required" in node:
                props = node.get("properties")
                if props is None:
                    # allowed only as a pure assertion inside if/allOf; still must be a string list
                    pass
                for r in node["required"]:
                    if not isinstance(r, str):
                        err(f"{name}{path}: required entry not a string: {r!r}")
                    elif props is not None and r not in props:
                        err(f"{name}{path}: required '{r}' missing from properties")
            if "enum" in node and (not isinstance(node["enum"], list) or not node["enum"]):
                err(f"{name}{path}: enum must be a non-empty array")
            if "pattern" in node:
                try:
                    re.compile(node["pattern"])
                except re.error as e:
                    err(f"{name}{path}: bad pattern: {e}")
        for k, v in node.items():
            if k in ("examples", "enum", "const", "required"):
                continue
            walk(v, name, f"{path}/{k}", docs)
    elif isinstance(node, list):
        for i, v in enumerate(node):
            walk(v, name, f"{path}/{i}", docs)


# ---------------------------------------------------------------------------------------------- instance validator
def type_ok(value, t):
    return {
        "string": isinstance(value, str),
        "number": isinstance(value, (int, float)) and not isinstance(value, bool),
        "integer": isinstance(value, int) and not isinstance(value, bool),
        "boolean": isinstance(value, bool),
        "object": isinstance(value, dict),
        "array": isinstance(value, list),
        "null": value is None,
    }[t]


def validate(value, schema, current, docs, path="$"):
    """Returns a list of error strings (empty = valid)."""
    out = []
    if schema is True or schema == {}:
        return out
    if "$ref" in schema:
        try:
            target, sub = resolve(schema["$ref"], current, docs)
        except KeyError:
            return out + [f"{path}: unresolved $ref {schema['$ref']}"]
        out += validate(value, sub, target, docs, path)
    if "type" in schema:
        ts = schema["type"] if isinstance(schema["type"], list) else [schema["type"]]
        if not any(type_ok(value, t) for t in ts):
            return out + [f"{path}: expected {ts}, got {type(value).__name__}"]
    if "enum" in schema and value not in schema["enum"]:
        out.append(f"{path}: {value!r} not in enum")
    if "const" in schema and value != schema["const"]:
        out.append(f"{path}: {value!r} != const {schema['const']!r}")
    if isinstance(value, str):
        if "pattern" in schema and not re.search(schema["pattern"], value):
            out.append(f"{path}: {value!r} does not match {schema['pattern']}")
        if "minLength" in schema and len(value) < schema["minLength"]:
            out.append(f"{path}: shorter than {schema['minLength']}")
    if isinstance(value, (int, float)) and not isinstance(value, bool) and "minimum" in schema:
        if value < schema["minimum"]:
            out.append(f"{path}: below minimum {schema['minimum']}")
    if isinstance(value, dict):
        for r in schema.get("required", []):
            if r not in value:
                out.append(f"{path}: missing required '{r}'")
        for k, sub in schema.get("properties", {}).items():
            if k in value:
                out += validate(value[k], sub, current, docs, f"{path}.{k}")
    if isinstance(value, list) and "items" in schema:
        for i, v in enumerate(value):
            out += validate(v, schema["items"], current, docs, f"{path}[{i}]")
    for sub in schema.get("allOf", []):
        out += validate(value, sub, current, docs, path)
    if "anyOf" in schema:
        if all(validate(value, sub, current, docs, path) for sub in schema["anyOf"]):
            out.append(f"{path}: matches none of anyOf")
    if "oneOf" in schema:
        n = sum(1 for sub in schema["oneOf"] if not validate(value, sub, current, docs, path))
        if n != 1:
            out.append(f"{path}: matches {n} of oneOf (need exactly 1)")
    if "if" in schema:
        if not validate(value, schema["if"], current, docs, path):
            if "then" in schema:
                out += validate(value, schema["then"], current, docs, path)
        elif "else" in schema:
            out += validate(value, schema["else"], current, docs, path)
    return out


def payload_def(schema, event_type):
    return schema.get("$defs", {}).get(event_type)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dir", default=HERE)
    ap.add_argument("--instances", help="JSONL file with envelopes to validate")
    ap.add_argument("--topic", help="topic for bare envelopes in --instances")
    args = ap.parse_args()

    docs = load_all(args.dir)
    if not docs:
        err("no *.schema.json found")
    ids = {}
    for name, doc in docs.items():
        if doc.get("$schema") != DRAFT:
            err(f"{name}: $schema must be {DRAFT}")
        sid = doc.get("$id")
        if not sid:
            err(f"{name}: missing $id")
        elif sid in ids:
            err(f"{name}: duplicate $id with {ids[sid]}")
        else:
            ids[sid] = name
            if not sid.endswith("/" + name):
                err(f"{name}: $id must end with the file name")
        walk(doc, name, "", docs)

    examples = mutations = event_types = 0
    if errors:  # instance checks need structurally sound schemas
        print(f"structural check FAILED ({len(errors)}):")
        for e in errors:
            print("  - " + e)
        return 1
    for name, doc in docs.items():
        event_types += len(doc.get("$defs", {})) if name not in ("common.schema.json",) else 0
        for i, ex in enumerate(doc.get("examples", [])):
            examples += 1
            problems = validate(ex, doc, name, docs)
            if problems:
                err(f"{name}: examples[{i}] ({ex.get('eventType')}) invalid: {problems[:3]}")
                continue
            # mutation: drop each required payload field -> must fail
            pdef = payload_def(doc, ex.get("eventType", ""))
            for field in (pdef or {}).get("required", []):
                bad = copy.deepcopy(ex)
                bad["payload"].pop(field, None)
                mutations += 1
                if not validate(bad, doc, name, docs):
                    err(f"{name}: {ex['eventType']} still valid without required '{field}' (validator/schema bug)")
            bad = copy.deepcopy(ex)
            bad["eventType"] = "NoSuchEvent"
            mutations += 1
            if not validate(bad, doc, name, docs):
                err(f"{name}: unknown eventType accepted")

    real = 0
    if args.instances:
        with open(args.instances, encoding="utf-8") as f:
            for n, line in enumerate(f, 1):
                line = line.strip()
                if not line:
                    continue
                rec = json.loads(line)
                topic = rec.get("topic", args.topic) if "envelope" in rec else args.topic
                env = rec.get("envelope", rec)
                if isinstance(env, str):
                    env = json.loads(env)
                schema_name = f"{topic}.schema.json"
                if schema_name not in docs:
                    err(f"{args.instances}:{n}: no schema for topic {topic!r}")
                    continue
                real += 1
                problems = validate(env, docs[schema_name], schema_name, docs)
                if problems:
                    err(f"{args.instances}:{n} {env.get('eventType')}: {problems[:5]}")

    print(f"schemas: {len(docs)}  payload defs: {event_types}  examples: {examples}  "
          f"mutations rejected: {mutations}  real instances: {real}")
    if errors:
        print(f"FAILED ({len(errors)}):")
        for e in errors:
            print("  - " + e)
        return 1
    print("OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
