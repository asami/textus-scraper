# Textus Scraper Phase 2 — Playwright Dynamic Scraping Checklist

This document tracks the detailed Phase 2 implementation. The summary status
and active work stack remain in `phase-2.md`.

## Checklist Rules

- A DONE item here must also be checked in the phase dashboard.
- Specs must not start an HTTP server, browser, Docker process, or other
  external I/O resource.
- Browser integration belongs in deterministic smoke scripts.
- Dynamic rendering must remain an explicit operation rather than a hidden
  static-fetch fallback.
- Design documents are promoted only after executable behavior is stable.

## DS-01: Dynamic Rendering Contract

Status: OPEN

### Objective

Freeze the public operation, security boundary, and ownership split before
adding Playwright implementation code.

### Detailed Tasks

- [ ] Add `RenderPage`, `RenderPageRequest`, and `RenderPageResult` to CML.
- [ ] Add the `BrowserWaitMode` vocabulary.
- [ ] Mark the rendered HTML body sensitive.
- [ ] Keep `FetchPage` unchanged and prohibit implicit dynamic fallback.
- [ ] Define deterministic validation for URL, wait mode, selector, timeout,
      and text limit.
- [ ] Update the static Textus Scraper specification with the dynamic operation
      boundary.

### Acceptance Criteria

- The generated contract distinguishes static fetch from dynamic render.
- The CML contract contains no Playwright- or Docker-specific implementation
  parameters beyond the provider-neutral rendering controls.

## DS-02: ToolchainRunner Browser Rendering SPI

Status: OPEN

### Objective

Expose provider-neutral browser rendering through CNCF's existing toolchain SPI.

### Detailed Tasks

- [ ] Add `renderWebPage` to `ToolchainRunner`.
- [ ] Add `RenderWebPageRequest` and `RenderedWebPageResponse`.
- [ ] Preserve the implicit CNCF `ExecutionContext` contract.
- [ ] Add SPI tracing metadata without page body, cookies, headers, or secrets.
- [ ] Add focused CNCF executable specs for tracing and provider delegation.
- [ ] Keep existing PDF conversion operations source- and behavior-compatible.

### Acceptance Criteria

- ToolchainRunner remains provider-neutral.
- Missing providers and provider failures return structured consequences.
- Existing toolchain SPI operations continue to pass their specs.

## DS-03: Playwright Toolchain Driver

Status: OPEN

### Objective

Implement deterministic Chromium page rendering in textus-toolchain-runner.

### Detailed Tasks

- [ ] Add a Playwright page-render command to the toolchain image wrapper.
- [ ] Support URL, wait mode, selector wait, and timeout.
- [ ] Return one deterministic structured response.
- [ ] Capture requested/final URL, status, title, HTML, and timestamp.
- [ ] Close page, context, and browser on success and failure.
- [ ] Route Docker/process execution through CNCF internal DSL facilities.
- [ ] Reject unsupported options and malformed tool output deterministically.
- [ ] Add fake-process executable specs and image-content checks.

### Acceptance Criteria

- Scala specs do not start Playwright.
- The Docker image exposes and validates the Playwright command.
- Process output separates structured response from diagnostics.

## DS-04: Textus Scraper RenderPage Implementation

Status: OPEN

### Objective

Bind the generated operation to ToolchainRunner and normalize its rendered HTML.

### Detailed Tasks

- [ ] Add the ToolchainRunner socket to the Scraper component.
- [ ] Introduce focused dynamic rendering logic behind ComponentFactory.
- [ ] Convert CML request values to `RenderWebPageRequest` structurally.
- [ ] Invoke ToolchainRunner through the installed SPI.
- [ ] Normalize rendered HTML through `HtmlPageExtractor`.
- [ ] Populate title, text, links, engine, browser, and timestamp.
- [ ] Return deterministic failure when ToolchainRunner is unavailable.
- [ ] Preserve `FetchPage` and `NavigateSite` behavior.

### Acceptance Criteria

- ComponentFactory remains a connection facade.
- Dynamic rendering logic does not invoke HTTP, Docker, Node.js, or Playwright
  directly.
- Generated API consumers do not depend on implementation classes.

## DS-05: Executable Specifications

Status: OPEN

### Objective

Lock the dynamic operation behavior without external I/O.

### Detailed Tasks

- [ ] Verify request properties reach a fake ToolchainRunner provider.
- [ ] Verify JavaScript-rendered fixture HTML is normalized into result fields.
- [ ] Verify same-origin links and text limits.
- [ ] Verify rendered HTML confidentiality metadata.
- [ ] Verify missing SPI, timeout, browser failure, malformed output, empty DOM,
      and invalid request failures.
- [ ] Verify CallTree metadata contains no rendered body or secret values.
- [ ] Re-run all static scraper executable specs.

### Acceptance Criteria

- Specs use Given/When/Then at setup, action, and expectation boundaries.
- No spec performs external I/O.

## DS-06: Packaged Playwright Smoke

Status: OPEN

### Objective

Prove real Playwright rendering through packaged CARs and the standard launcher.

### Detailed Tasks

- [ ] Add a local fixture whose target content is inserted by JavaScript.
- [ ] Confirm static `FetchPage` does not see the generated content.
- [ ] Confirm dynamic `RenderPage` sees the generated content.
- [ ] Resolve textus-toolchain-runner and textus-scraper from normal CAR
      repositories.
- [ ] Start through the standard `cncf` launcher.
- [ ] Verify ToolchainRunner SPI injection and CallTree operation nesting.
- [ ] Verify the rendered body is not printed in observability output.

### Acceptance Criteria

- The smoke uses neither a flattened classpath nor dependency development-dir
  overrides.
- Test-owned configuration isolates user state.

## DS-07: ArtScene Dynamic Driver

Status: OPEN

### Objective

Use one JavaScript-dependent museum source to verify explicit application use.

### Detailed Tasks

- [ ] Select and record one source that static scraping cannot read reliably.
- [ ] Add an explicit ArtScene dynamic fetch method or official dynamic driver.
- [ ] Call `TextusScraperApi.RenderPage` through the generated socket.
- [ ] Keep ArtScene domain parsing and status preservation in ArtScene.
- [ ] Verify static facilities do not invoke Playwright.
- [ ] Record facilities that still need dynamic scraping without prematurely
      claiming official-driver support.

### Acceptance Criteria

- Dynamic rendering occurs only when selected by facility fetch configuration.
- ArtScene imports no Textus Scraper implementation package.

## DS-08: Documentation and Closure

Status: OPEN

### Objective

Promote the verified behavior and close Phase 2.

### Detailed Tasks

- [ ] Update `docs/spec/textus-scraper-car.md`.
- [ ] Update the Textus Scraper README and online component manual.
- [ ] Update CNCF/toolchain developer guidance where the SPI contract changes.
- [ ] Run full tests in CNCF, textus-toolchain-runner, textus-scraper, and the
      ArtScene driver.
- [ ] Run CAR lint for all dirty CAR repositories.
- [ ] Run the packaged Playwright smoke.
- [ ] Run `git diff --check` in every changed repository.
- [ ] Mark Phase 2 closed only after all completion conditions pass.

### Acceptance Criteria

- Authoritative documentation matches executable behavior.
- Deferred authenticated browsing, screenshots, worker pooling, and reusable
  event extraction remain explicit.
