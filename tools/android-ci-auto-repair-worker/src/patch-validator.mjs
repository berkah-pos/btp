import { isSafeRepositoryPath, validateProposal } from "./protocol.mjs";

const ASSERTION_PATTERN = /\b(?:assert(?:Equals|NotEquals|True|False|Null|NotNull|That|Throws|All)?|expect|verify|shouldBe|shouldThrow|assertThat)\b/g;

export function isTestFilePath(path) {
  return /(^|\/)(?:test|tests|androidTest|androidTests|spec|specs)(\/|$)/i.test(path) ||
    /(?:Test|Tests|Spec|\.test|\.spec)\.(?:kt|kts|java|js|jsx|ts|tsx|py|mjs|cjs)$/i.test(path) ||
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
  const containsExistingTests = extractTestIdentifiers(before).size > 0;
  const sourceIsTest = isTestFilePath(path) || containsExistingTests;
  const destinationIsTest = isTestFilePath(destination);
  if ((sourceIsTest || destinationIsTest) && (after !== before || destination !== path)) {
    throw new TypeError(
      "AI repair may not modify, delete, or rename an existing test file; preserve its assertions and repair implementation source instead."
    );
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
      files.set(operation.path, operation.content);
      changed.add(operation.path);
      continue;
    }

    if (operation.operation === "delete") {
      assertExistingTestFileImmutable(operation.path, before, null);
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
