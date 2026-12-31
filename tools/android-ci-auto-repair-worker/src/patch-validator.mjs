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
  return (source.match(ASSERTION_PATTERN) ?? []).length;
}

/**
 * Extract complete assertion calls, including their original arguments.
 * This protects the behavioral expectation, not merely the number of calls.
 */
export function extractAssertionExpressions(source) {
  const expressions = [];
  for (const match of source.matchAll(ASSERTION_PATTERN)) {
    let open = match.index + match[0].length;
    while (/\s/.test(source[open] ?? "")) open += 1;
    if (source[open] !== "(") continue;

    let depth = 0;
    let quote = null;
    let escaped = false;
    for (let index = open; index < source.length; index += 1) {
      const char = source[index];
      if (quote !== null) {
        if (escaped) {
          escaped = false;
        } else if (char === "\\") {
          escaped = true;
        } else if (char === quote) {
          quote = null;
        }
        continue;
      }

      if (char === "'" || char === '"' || char === "`") {
        quote = char;
      } else if (char === "(") {
        depth += 1;
      } else if (char === ")") {
        depth -= 1;
        if (depth === 0) {
          expressions.push(source.slice(match.index, index + 1));
          break;
        }
      }
    }
  }
  return expressions;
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

function assertTestInvariants(path, before, after, newPath = null) {
  const isTestPath = isTestFilePath(path) || (newPath !== null && isTestFilePath(newPath));
  if (!isTestPath) return;

  if (after === null) {
    throw new TypeError("A patch cannot delete or move an existing test file.");
  }
  if (before === null) return;

  const identifiers = extractTestIdentifiers(before);
  if (identifiers.size === 0 && before !== after) {
    throw new TypeError("A patch cannot rewrite an existing test file without discoverable test identifiers.");
  }

  const afterIdentifiers = extractTestIdentifiers(after);
  const removed = [...identifiers].filter((identifier) => !afterIdentifiers.has(identifier));
  if (removed.length > 0) {
    throw new TypeError("A patch removed existing test case(s): " + removed.join(", "));
  }

  const beforeAssertions = extractAssertionExpressions(before);
  const afterAssertions = extractAssertionExpressions(after);
  const available = new Map();
  for (const expression of afterAssertions) {
    available.set(expression, (available.get(expression) ?? 0) + 1);
  }
  const changedOrRemoved = [];
  for (const expression of beforeAssertions) {
    const remaining = available.get(expression) ?? 0;
    if (remaining === 0) {
      changedOrRemoved.push(expression.slice(0, 160));
    } else {
      available.set(expression, remaining - 1);
    }
  }
  if (changedOrRemoved.length > 0) {
    throw new TypeError(
      "A patch changed or removed existing test assertion(s): " + changedOrRemoved.join(" | "),
    );
  }
  if (countAssertions(after) < countAssertions(before)) {
    throw new TypeError("A patch reduced the existing test assertion count.");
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
      assertTestInvariants(operation.path, before, renamedContent, operation.new_path);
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
