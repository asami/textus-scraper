# Textus Scraper Phase 2 — Playwright Dynamic Scraping

status = closed

## 1. Purpose

Phase 2 adds an explicit Playwright-backed dynamic page rendering operation to
Textus Scraper. Static HTTP fetching remains the responsibility of `FetchPage`;
dynamic rendering is exposed separately as `RenderPage` so callers can select
the higher-cost browser route intentionally.

The Playwright runtime is provided through the CNCF `ToolchainRunner` SPI.
Textus Scraper must not invoke Node.js, Docker, Playwright, or an external
process directly.

## 2. Scope

- Add `Scraping.RenderPage` to the generated `TextusScraperApi` contract.
- Add a provider-neutral Web page rendering operation to `ToolchainRunner`.
- Implement the Playwright/Chromium driver in textus-toolchain-runner.
- Normalize rendered HTML through the existing Textus Scraper JSoup path.
- Preserve sensitive HTML handling and CNCF CallTree observability.
- Verify JavaScript-generated DOM through a packaged standard-launcher smoke.
- Use ArtScene as the first application driver for an explicitly
  browser-dependent facility source.

Scope boundaries:

- `FetchPage` does not gain a `dynamic` flag.
- Static operations do not fall back to Playwright implicitly.
- Specs do not perform network, Docker, browser, or other external I/O.
- Phase 2 does not add authenticated browser profiles, arbitrary JavaScript
  injection, screenshots, PDF generation, or browser worker pooling.
- Reusable `ExtractEvents` profiles remain separate later work.

## 3. Operation Contract

`Scraping.RenderPage` is a `COMMAND` with `RenderPageRequest` input and
`RenderPageResult` output.

The request contains:

- required `url`;
- optional `wait_until` (`load`, `domcontentloaded`, or `networkidle`);
- optional `wait_for_selector`;
- optional `user_agent` for a reviewed source profile;
- optional `browser_profile` (`standard` or explicitly reviewed site compatibility);
- optional `timeout_seconds`;
- optional `max_text_chars`.

The result contains:

- requested URL and final URL;
- HTTP status when available;
- page title, visible text, sensitive rendered HTML body, and same-origin
  candidate links;
- rendering engine, browser, and rendered timestamp.

Textus Scraper owns HTML normalization and link extraction. ToolchainRunner owns
browser execution and returns rendered page data without ArtScene concepts.

## 4. Execution Boundary

```text
TextusScraperApi.RenderPage
  -> Textus Scraper dynamic rendering logic
  -> ToolchainRunner.renderWebPage
  -> textus-toolchain-runner
  -> Playwright / Chromium
  -> rendered page response
  -> Textus Scraper JSoup normalization
  -> RenderPageResult
```

The `ToolchainRunner` call uses `ExecutionContext`. CNCF records the SPI call and
tool execution in CallTree without recording rendered HTML, cookies, request
headers, credentials, or other sensitive payloads.

## 5. Active Work Stack

- A (DONE): DS-01 — Freeze the dynamic rendering contract and open Phase 2.
- B (DONE): DS-02 — Add provider-neutral browser rendering to ToolchainRunner.
- C (DONE): DS-03 — Implement the Playwright/Chromium toolchain driver.
- D (DONE): DS-04 — Add and implement Textus Scraper `RenderPage`.
- E (DONE): DS-05 — Add executable specifications without external I/O.
- F (DONE): DS-06 — Verify packaged dynamic rendering through the launcher.
- G (DONE): DS-07 — Apply the explicit dynamic route to an ArtScene driver.
- H (DONE): DS-08 — Promote documentation and close Phase 2.
- Post-closure (DONE): DS-09 — Add explicit reviewed browser identity
  compatibility and verify it with a real local Playwright smoke.

Next-phase guidance:

- Keep authenticated browser profiles, screenshots, browser worker pooling,
  reusable extraction profiles, and additional reviewed browser-backed
  application drivers outside the closed Phase 2 scope.

## 6. Development Items

- [x] DS-01: Freeze the Phase 2 operation and security contract.
- [x] DS-02: Extend the CNCF ToolchainRunner SPI.
- [x] DS-03: Add the Playwright driver to textus-toolchain-runner.
- [x] DS-04: Implement `TextusScraperApi.RenderPage`.
- [x] DS-05: Add focused executable specifications.
- [x] DS-06: Run a deterministic packaged Playwright smoke.
- [x] DS-07: Verify one explicit ArtScene dynamic source.
- [x] DS-08: Update authoritative documentation and close Phase 2.
- [x] DS-09: Keep literal User-Agent behavior separate from explicit reviewed
      site compatibility and verify both browser profiles.

Detailed task tracking is recorded in `phase-2-checklist.md`.

## 7. Completion Conditions

Phase 2 closes only after verifying that:

- `RenderPage` is published in the contract-only Textus Scraper API JAR;
- Playwright is invoked only through the ExecutionContext-aware ToolchainRunner
  SPI route;
- specs use fake providers and perform no external I/O;
- a packaged standard-launcher smoke obtains JavaScript-generated DOM;
- static `FetchPage` and `NavigateSite` behavior remains unchanged;
- dynamic failures are structured and never trigger hidden static fallback;
- rendered HTML remains sensitive and absent from CallTree;
- ArtScene uses the dynamic route only when its fetch method explicitly selects
  it;
- CNCF, textus-toolchain-runner, textus-scraper, and the ArtScene driver pass
  their required validation.

## 8. Authoritative Inputs

- `docs/spec/textus-scraper-car.md`
- `docs/phase/phase-1.md`
- `docs/journal/2026/07/2026-07-10-component-consumption-patterns.md`
- CNCF `org.goldenport.cncf.spi.toolchain.runner.ToolchainRunner`
- textus-toolchain-runner Playwright/Chromium Docker runtime

## 9. Closure Record

Phase 2 closed on 2026-07-12 with:

- CNCF full suite: 1649 tests passed, 1 canceled, 1 ignored, 59 pending;
- textus-toolchain-runner full suite: 8 tests passed;
- textus-scraper full suite: 11 tests passed;
- textus-art-scene full suite: 249 tests passed, 1 canceled;
- packaged Playwright smoke passing through repository-resolved Scraper and
  ToolchainRunner CARs, generated DOM, nested SPI CallTree, and HTML redaction;
- CAR lint reporting no failures for all three CAR repositories;
- HTML and Markdown online component manuals packaged in the Textus Scraper
  CAR.

Release-readiness lint still reports the pre-existing ABI manifest warning for
the CAR repositories and intentional sbt-cozy SNAPSHOT usage in Textus Scraper
and ArtScene development. Those warnings do not change the verified Phase 2
runtime contract and remain release preparation work.

## 10. Post-Closure Maintenance

DS-09 adds a provider-neutral `browser_profile` request field after operational
testing showed that one reviewed source requires coherent Chromium client hints
and reduced automation disclosure in addition to a literal User-Agent. The
default `standard` profile does neither. The behavior is verified by
`scripts/check-render-web-page-browser-profile.sh` in textus-toolchain-runner
using a local HTTP fixture and the real Docker/Playwright runtime.

ArtScene's Yamanashi driver explicitly selects
`reviewed_site_compatibility`; ordinary static and browser-backed callers keep
standard behavior. This maintenance does not add authenticated sessions,
arbitrary headers, application-side Docker execution, or implicit dynamic
fallback.

Operational ArtScene migration on 2026-07-14 added two provider-neutral static
extraction capabilities without reopening Phase 2:

- `exclude_contains` rejects records when any normalized scalar or collection
  field value contains one of the configured literal values. Facility-specific
  vocabulary remains in the consuming CAR rule/profile.
- flexible period parsing recognizes two complete numeric dates separated only
  by whitespace and optional English weekday labels, such as
  `2026/10/03 SAT 2026/12/27 SUN`.

Both capabilities are covered by deterministic Textus Scraper specifications
and were verified through ArtScene's packaged Scraper CAR path against six
targeted official museum sites.
