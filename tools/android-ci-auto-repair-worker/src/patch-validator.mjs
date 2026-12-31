import { isSafeRepositoryPath, validateProposal } from "./protocol.mjs";

const ASSERTION_PATTERN = /\b(?:assert(?:Equals|NotEquals|True|False|Null|NotNull|That|Throws|All)?|expect|verify|shouldBe|shouldThrow|assertThat)\b/g;

export function isTestFilePath(path) {
  return /(^|\/)(?:test|tests|androidTest|androidTests|spec|specs)(\/|$)/i.test(path) ||
    /(?:Test|Tests|Spec|\\.test|\\.spec)\\.(?:kt|kts|java|js|jsx|ts|tsx|py|mjs|cjs)$/i.test(path) ||
    /^test_[^/]+\.py$/i.test(path);
}

export function extractTestIdentifiers(source) {
  const identifiers = new Set();
  const patterns = [
    /@Test\b[\s\S]{0,240}?\b(?:fun|void)\s+([A-Za-z_$][\w$]*)\s*\(/g,
    /^\s*(?:async\s+)?def\s+(test_[A-Za-z0-9_]+)\s*\(/gm,
    /\b(?:test|it)\s*\(\s*(["'])(.*?)\1/g,
  ];
  for (const pattern of patterns) {
    for (const match of source.matchAll(pattern)) {
      const name = match[2] ?? match[1];
      if (name) identifiers.add(name);
    }
  }
  return identifiers;
}

export function countAssertions(source) {
  return (source.match(ASSERTION_PATTERN) ?? []).length;
}

function normaliseAssertionExpression(value) {
  return value.replace(/\s+/g, " ").trim();
}

function extractAssertionExpressions(source) {
  const expressions = [];
  for (const match of source.matchAll(ASSERTION_PATTERN)) {
    const start = match.index;
    let open = match.index + match[0].length;
    while (/\s/.test(source[open] ?? "")) open += 1;
    if (source[open] !== "(") {
      const end = source.indexOf("\n", start);
      expressions.push(normaliseAssertionExpression(source.slice(start, end < 0 ? source.length : end)));
      continue;
    }

    let depth = 0;
    let quote = null;
    let escaped = false;
    let lineComment = false;
    let blockComment = false;
    let end = open;
    for (; end < source.length; end += 1) {
      const current = source[end];
      const next = source[end + 1];
      if (lineComment) {
        if (current === "\n") lineComment = false;
        continue;
      }
      if (blockComment) {
        if (current === "*" && next === "/") {
          blockComment = false;
          end += 1;
        }
        continue;
      }
      if (quote) {
        if (escaped) {
          escaped = false;
          continue;
        }
        if (current === "\\") {
          escaped = true;
          continue;
        }
        if (current === quote) quote = null;
        continue;
      }
      if (current === "/" && next === "/") {
        lineComment = true;
        end += 1;
        continue;
      }
      if (current === "/" && next === "*") {
        blockComment = true;
        end += 1;
        continue;
      }
      if (current === "'" || current === "\"" || current === "\`") {
        quote = current;
        continue;
      }
      if (current === "(") depth += 1;
      if (current === ")") {
        depth -= 1;
        if (depth === 0) break;
      }
    }
    expressions.push(normaliseAssertionExpression(source.slice(start, Math.min(source.length, end + 1))));
  }
  return expressions;
}

const DISABLED_TEST_PATTERN =
  /@(?:Ignore|Disabled|Skip)\b|@pytest\.mark\.skip(?:if)?\b|@unittest\.skip(?:If)?\b|\b(?:describe|context|it|test|suite)\.(?:skip|only)\s*\(|\b(?:xit|xdescribe|xtest)\s*\(/g;

function countDisabledTestMarkers(source) {
  return (source.match(DISABLED_TEST_PATTERN) ?? []).length;
}

function requireTextFile(path, content) {
  if (!isSafeRepositoryPath(path)) throw new TypeError("Unsafe repository path: " + path);
  if (typeof content !== "string" || content.includes("\0")) {
    throw new TypeError("Only UTF-8 text files without NUL bytes are accepted: " + path);
  }
  for (let index = 0; index < content.length; index += 1) {
    const code = content.charCodeAt(index);
    if (code < 32 && code !== 9 && code !== 10 && code !== 13) {
      throw new TypeError("Non-text control byte detected in " + path);
    }
  }
}

function assertExistingTestFileImmutable(path, before, after, destination = path) {
  const sourceContainsTests = extractTestIdentifiers(before).size > 0;
  const sourceIsTest = isTestFilePath(path) || sourceContainsTests;
  const destinationIsTest = isTestFilePath(destination);

  if ((sourceIsTest || destinationIsTest) && (after !== before || destination !== path)) {
    throw new TypeError(
      "AI repair may not modify, delete, or rename an existing test file; preserve its assertions and repair implementation source instead."
    );
  }
}

function assertTestInvariants(path, before, after) {
  const identifiers = extractTestIdentifiers(before);
  if (isTestFilePath(path) && identifiers.size === 0 && after === null) {
    throw new TypeError("Deleting or moving a test file without discoverable test identifiers is not allowed.");
  }
  if (identifiers.size === 0) return;

  if (after === null) {
    throw new TypeError("A patch cannot delete a file containing existing test cases.");
  }
  const afterIdentifiers = extractTestIdentifiers(after);
  const removed = [...identifiers].filter((identifier) => !afterIdentifiers.has(identifier));
  if (removed.length > 0) {
    throw new TypeError("A patch removed existing test case(s): " + removed.join(", "));
  }
  if (countAssertions(after) < countAssertions(before)) {
    throw new TypeError("A patch reduced the existing test assertion count.");
  }
  const originalAssertions = extractAssertionExpressions(before);
  const nextAssertions = extractAssertionExpressions(after);
  const nextCounts = new Map();
  for (const expression of nextAssertions) {
    nextCounts.set(expression, (nextCounts.get(expression) ?? 0) + 1);
  }
  for (const expression of originalAssertions) {
    const remaining = nextCounts.get(expression) ?? 0;
    if (remaining === 0) {
      throw new TypeError("A patch changed or removed an existing test assertion.");
    }
    nextCounts.set(expression, remaining - 1);
  }
  if (countDisabledTestMarkers(after) > countDisabledTestMarkers(before)) {
    throw new TypeError("A patch disabled or isolated an existing test.");
  }
}

export function validateAndApplyPatch(proposal, baseFiles) {
  validateProposal(proposal);
  if (proposal.decision !== "patch") {
    return { files: new Map(baseFiles), changed_paths: [], decision: proposal.decision };
  }
  if (!(baseFiles instanceof Map)) {
    throw new TypeError("baseFiles must be a Map of repository-relative paths to text.");
  }

  const files = new Map(baseFiles);
  const changed = new Set();
  const sources = new Set();

  for (const operation of proposal.patch) {
    if (!isSafeRepositoryPath(operation.path)) {
      throw new TypeError("Unsafe patch source path.");
    }
    if (sources.has(operation.path)) {
      throw new TypeError("A patch may address each source path only once.");
    }
    sources.add(operation.path);

    const exists = files.has(operation.path);
    const before = exists ? files.get(operation.path) : null;

    if (operation.operation === "add") {
      if (exists) throw new TypeError("Cannot add an existing path: " + operation.path);
      requireTextFile(operation.path, operation.content);
      files.set(operation.path, operation.content);
      changed.add(operation.path);
      continue;
    }

    if (!exists) throw new TypeError("Patch source file is missing from validated context: " + operation.path);

    if (operation.operation === "replace") {
      requireTextFile(operation.path, operation.content);
      assertExistingTestFileImmutable(operation.path, before, operation.content);
      assertTestInvariants(operation.path, before, operation.content);
      files.set(operation.path, operation.content);
      changed.add(operation.path);
      continue;
    }

    if (operation.operation === "delete") {
      assertExistingTestFileImmutable(operation.path, before, null);
      assertTestInvariants(operation.path, before, null);
      files.delete(operation.path);
      changed.add(operation.path);
      continue;
    }

    if (operation.operation === "rename") {
      if (!isSafeRepositoryPath(operation.new_path)) throw new TypeError("Unsafe rename destination.");
      if (files.has(operation.new_path)) throw new TypeError("Rename destination already exists: " + operation.new_path);
      const renamedContent = operation.content === undefined ? before : operation.content;
      requireTextFile(operation.new_path, renamedContent);
      assertExistingTestFileImmutable(operation.path, before, renamedContent, operation.new_path);
      assertTestInvariants(operation.path, before, renamedContent);
      files.delete(operation.path);
      files.set(operation.new_path, renamedContent);
      changed.add(operation.path);
      changed.add(operation.new_path);
      continue;
    }

    throw new TypeError("Unsupported patch operation.");
  }

  return {
    files,
    changed_paths: [...changed].sort(),
    decision: "patch",
  };
}
