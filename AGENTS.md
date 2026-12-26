# Project guidance

This repository contains a Maven plugin that resolves EXPath packages from the eXist-db Public Repo.

## Project layout

- `src/main/java/org/exist/maven/plugins/publicxarrepo/` contains the Maven goals and supporting utilities.
- `src/test/java/org/exist/maven/plugins/publicxarrepo/` contains unit tests for the goals and utilities.
- `src/test/resources/` contains Maven plugin test fixtures.

## Java and build

- The project targets Java 11 or newer.
- Run the local test and verification suites with Maven. A CI-equivalent verification that omits network-dependent Invoker tests is:
  `mvn -B verify -Dinvoker.skip=true`
- For focused goal tests, use the relevant `-Dtest=...` class selector and retain `-Dinvoker.skip=true`.
- Invoker tests that contact the live package repository require network access; do not treat them as equivalent to the local unit tests.

## Implementation guidance

- Follow the surrounding Java style and Maven Mojo conventions; keep changes focused.
- `ResolveMojo` uses Java's native `java.net.http.HttpClient`. Preserve Maven settings-based proxy selection, retry behavior, response stream cleanup, SHA-256 verification, and cache fallback when changing package resolution.
- Prefer deterministic tests with local HTTP servers for HTTP behavior rather than depending on the live repository.
- When changing package resolution or its configuration, update the relevant tests and user-facing documentation as needed.
