# Textus Scraper Phase 2 — Playwright Dynamic Scraping

status = active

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
- Use ArtScene as the first application driver for an explicitly dynamic
  facility source.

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
- E (NEXT): DS-05 — Add executable specifications without external I/O.
- F (OPEN): DS-06 — Verify packaged dynamic rendering through the launcher.
- G (OPEN): DS-07 — Apply the explicit dynamic route to an ArtScene driver.
- H (OPEN): DS-08 — Promote documentation and close Phase 2.

Resume hint:

- Start DS-05 by specifying ToolchainRunner delegation, rendered HTML
  normalization, confidentiality, and structured failure behavior with fake
  providers only.

## 6. Development Items

- [x] DS-01: Freeze the Phase 2 operation and security contract.
- [x] DS-02: Extend the CNCF ToolchainRunner SPI.
- [x] DS-03: Add the Playwright driver to textus-toolchain-runner.
- [x] DS-04: Implement `TextusScraperApi.RenderPage`.
- [ ] DS-05: Add focused executable specifications.
- [ ] DS-06: Run a deterministic packaged Playwright smoke.
- [ ] DS-07: Verify one explicit ArtScene dynamic source.
- [ ] DS-08: Update authoritative documentation and close Phase 2.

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
