import { isSafeRepositoryPath, validateProposal } from "./protocol.mjs";

const ASSERTION_PATTERN = /\b(?:assert(?:Equals|NotEquals|True|False|Null|NotNull|That|Throws|All)?|expect|verify|shouldBe|shouldThrow|assertThat)\b/g;

export function isTestFilePath(path) {
  return /(^|\/)(?:test|tests|androidTest|androidTests|spec|specs)(\/|$)/i.test(path) ||
    /(?:Test|Tests|Spec)\.(?:kt|kts|java|js|jsx|ts|tsx|py|mjs|cjs)$/i.test(path) ||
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
  const pattern = new RegExp(ASSERTION_PATTERN.source, "g");
  return [...source.matchAll(pattern)].length;
}

// Preserve the complete source text of every existing assertion call. A model
// must repair implementation code, not rewrite an expectation to bless a defect.
// This intentionally fails closed when an assertion's formatting/content changes.
export function extractAssertionStatements(source) {
  if (typeof source !== "string") throw new TypeError("Assertion source must be text.");
  const pattern = new RegExp(ASSERTION_PATTERN.source, "g");
  const statements = [];

  for (const match of source.matchAll(pattern)) {
    let cursor = match.index + match[0].length;
    while (cursor < source.length && /\s/.test(source[cursor])) cursor += 1;

    if (source[cursor] !== "(") {
      const newline = source.indexOf("\n", cursor);
      statements.push(source.slice(match.index, newline < 0 ? source.length : newline).trim());
      continue;
    }

    let depth = 0;
    let quote = null;
    let escaped = false;
    let lineComment = false;
    let blockComment = false;
    let tripleQuoted = false;
    let end = source.length;

    for (let index = cursor; index < source.length; index += 1) {
      const char = source[index];
      const next = source[index + 1];

      if (lineComment) {
        if (char === "\n") lineComment = false;
        continue;
      }
      if (blockComment) {
        if (char === "*" && next === "/") {
          blockComment = false;
          index += 1;
        }
        continue;
      }
      if (tripleQuoted) {
        if (source.slice(index, index + 3) === '"""') {
          tripleQuoted = false;
          index += 2;
        }
        continue;
      }
      if (quote !== null) {
        if (escaped) {
          escaped = false;
          continue;
        }
        if (char === "\\") {
          escaped = true;
          continue;
        }
        if (char === quote) quote = null;
        continue;
      }
      if (char === "/" && next === "/") {
        lineComment = true;
        index += 1;
        continue;
      }
      if (char === "/" && next === "*") {
        blockComment = true;
        index += 1;
        continue;
      }
      if (source.slice(index, index + 3) === '"""') {
        tripleQuoted = true;
        index += 2;
        continue;
      }
      if (char === "'" || char === '"' || char === String.fromCharCode(96)) {
        quote = char;
        continue;
      }
      if (char === "(") depth += 1;
      if (char === ")") {
        depth -= 1;
        if (depth === 0) {
          end = index + 1;
          break;
        }
      }
    }

    statements.push(source.slice(match.index, end).trim());
  }
  return statements;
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

  const remainingAssertions = extractAssertionStatements(after);
  for (const original of extractAssertionStatements(before)) {
    const index = remainingAssertions.indexOf(original);
    if (index < 0) {
      throw new TypeError("A patch modified or removed an existing test assertion.");
    }
    remainingAssertions.splice(index, 1);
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
      assertTestInvariants(operation.path, before, operation.content);
      files.set(operation.path, operation.content);
      changed.add(operation.path);
      continue;
    }

    if (operation.operation === "delete") {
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
