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

Status: DONE

### Objective

Freeze the public operation, security boundary, and ownership split before
adding Playwright implementation code.

### Detailed Tasks

- [x] Add `RenderPage`, `RenderPageRequest`, and `RenderPageResult` to CML.
- [x] Add the `BrowserWaitMode` vocabulary.
- [x] Mark the rendered HTML body sensitive.
- [x] Keep `FetchPage` unchanged and prohibit implicit dynamic fallback.
- [x] Define deterministic validation for URL, wait mode, selector, timeout,
      and text limit.
- [x] Update the static Textus Scraper specification with the dynamic operation
      boundary.

### Acceptance Criteria

- The generated contract distinguishes static fetch from dynamic render.
- The CML contract contains no Playwright- or Docker-specific implementation
  parameters beyond the provider-neutral rendering controls.

## DS-02: ToolchainRunner Browser Rendering SPI

Status: DONE

### Objective

Expose provider-neutral browser rendering through CNCF's existing toolchain SPI.

### Detailed Tasks

- [x] Add `renderWebPage` to `ToolchainRunner`.
- [x] Add `RenderWebPageRequest` and `RenderedWebPageResponse`.
- [x] Preserve the implicit CNCF `ExecutionContext` contract.
- [x] Add SPI tracing metadata without page body, cookies, headers, or secrets.
- [x] Add focused CNCF executable specs for tracing and provider delegation.
- [x] Keep existing PDF conversion operations source- and behavior-compatible.

### Acceptance Criteria

- ToolchainRunner remains provider-neutral.
- Missing providers and provider failures return structured consequences.
- Existing toolchain SPI operations continue to pass their specs.

## DS-03: Playwright Toolchain Driver

Status: DONE

### Objective

Implement deterministic Chromium page rendering in textus-toolchain-runner.

### Detailed Tasks

- [x] Add a Playwright page-render command to the toolchain image wrapper.
- [x] Support URL, wait mode, selector wait, and timeout.
- [x] Return one deterministic structured response.
- [x] Capture requested/final URL, status, title, HTML, and timestamp.
- [x] Close page, context, and browser on success and failure.
- [x] Route Docker/process execution through CNCF internal DSL facilities.
- [x] Reject unsupported options and malformed tool output deterministically.
- [x] Add fake-process executable specs and image-content checks.

### Acceptance Criteria

- Scala specs do not start Playwright.
- The Docker image exposes and validates the Playwright command.
- Process output separates structured response from diagnostics.

## DS-04: Textus Scraper RenderPage Implementation

Status: DONE

### Objective

Bind the generated operation to ToolchainRunner and normalize its rendered HTML.

### Detailed Tasks

- [x] Add the ToolchainRunner socket to the Scraper component.
- [x] Introduce focused dynamic rendering logic behind ComponentFactory.
- [x] Convert CML request values to `RenderWebPageRequest` structurally.
- [x] Invoke ToolchainRunner through the installed SPI.
- [x] Normalize rendered HTML through `HtmlPageExtractor`.
- [x] Populate title, text, links, engine, browser, and timestamp.
- [x] Return deterministic failure when ToolchainRunner is unavailable.
- [x] Preserve `FetchPage` and `NavigateSite` behavior.

### Acceptance Criteria

- ComponentFactory remains a connection facade.
- Dynamic rendering logic does not invoke HTTP, Docker, Node.js, or Playwright
  directly.
- Generated API consumers do not depend on implementation classes.

## DS-05: Executable Specifications

Status: DONE

### Objective

Lock the dynamic operation behavior without external I/O.

### Detailed Tasks

- [x] Verify request properties reach a fake ToolchainRunner provider.
- [x] Verify JavaScript-rendered fixture HTML is normalized into result fields.
- [x] Verify same-origin links and text limits.
- [x] Verify rendered HTML confidentiality metadata.
- [x] Verify missing SPI, timeout, browser failure, malformed output, empty DOM,
      and invalid request failures.
- [x] Verify CallTree metadata contains no rendered body or secret values.
- [x] Re-run all static scraper executable specs.

### Acceptance Criteria

- Specs use Given/When/Then at setup, action, and expectation boundaries.
- No spec performs external I/O.

## DS-06: Packaged Playwright Smoke

Status: DONE

### Objective

Prove real Playwright rendering through packaged CARs and the standard launcher.

### Detailed Tasks

- [x] Add a local fixture whose target content is inserted by JavaScript.
- [x] Confirm static `FetchPage` does not see the generated content.
- [x] Confirm dynamic `RenderPage` sees the generated content.
- [x] Resolve textus-toolchain-runner and textus-scraper from normal CAR
      repositories.
- [x] Start through the standard `cncf` launcher.
- [x] Verify ToolchainRunner SPI injection and CallTree operation nesting.
- [x] Verify the rendered body is redacted in CallTree observability output.

### Acceptance Criteria

- The smoke uses neither a flattened classpath nor dependency development-dir
  overrides.
- Smoke-owned launcher configuration and fixture state stay below `target`;
  packaged CAR lookup intentionally uses the normal `~/.cncf/local` repository.

## DS-07: ArtScene Dynamic Driver

Status: DONE

### Objective

Use one browser-dependent museum source to verify explicit application use.

### Detailed Tasks

- [x] Select and record one source that static scraping cannot read reliably.
- [x] Add an explicit ArtScene dynamic official driver.
- [x] Call `TextusScraperApi.RenderPage` through the generated socket.
- [x] Keep ArtScene domain parsing and status preservation in ArtScene.
- [x] Verify static facilities do not invoke Playwright.
- [x] Record facilities that still need dynamic scraping without prematurely
      claiming official-driver support.

### Acceptance Criteria

- Dynamic rendering occurs only when selected by facility fetch configuration.
- ArtScene imports no Textus Scraper implementation package.

## DS-08: Documentation and Closure

Status: DONE

### Objective

Promote the verified behavior and close Phase 2.

### Detailed Tasks

- [x] Update `docs/spec/textus-scraper-car.md`.
- [x] Update the Textus Scraper README and online component manual.
- [x] Update CNCF/toolchain developer guidance where the SPI contract changes.
- [x] Run full tests in CNCF, textus-toolchain-runner, textus-scraper, and the
      ArtScene driver.
- [x] Run CAR lint for all dirty CAR repositories.
- [x] Run the packaged Playwright smoke.
- [x] Run `git diff --check` in every changed repository.
- [x] Mark Phase 2 closed only after all completion conditions pass.

### Acceptance Criteria

- Authoritative documentation matches executable behavior.
- Deferred authenticated browsing, screenshots, worker pooling, and reusable
  event extraction remain explicit.

## DS-09: Reviewed Browser Identity Compatibility

Status: DONE

### Objective

Keep literal User-Agent handling separate from the reviewed source
compatibility behavior required by the Yamanashi official driver.

### Detailed Tasks

- [x] Add `BrowserIdentityProfile` with `standard` and
      `reviewed_site_compatibility` values.
- [x] Preserve standard browser automation disclosure for literal User-Agent
      requests.
- [x] Require explicit reviewed compatibility before Chromium client hints and
      automation disclosure are adjusted.
- [x] Reject reviewed compatibility without a Google Chrome User-Agent.
- [x] Add a real Docker/Playwright smoke against a local HTTP fixture.
- [x] Verify ArtScene selects reviewed compatibility only for Yamanashi.

### Acceptance Criteria

- Standard and reviewed profiles are behaviorally distinct and executable.
- ArtScene continues to use `TextusScraperApi.RenderPage`; it does not invoke
  Docker or Playwright directly.
