# Textus Scraper CAR Specification

## Purpose

Textus Scraper provides reusable scraping primitives for Textus/CNCF CARs. It centralizes static HTML fetching, visible text extraction, same-site source navigation, and future dynamic browser scraping so application CARs do not duplicate low-level scraping behavior.

## Scope

The implementation supports static scraping:

- fetch HTML through the CNCF internal HTTP DSL
- parse HTML with JSoup
- extract visible page text and page titles
- identify same-origin candidate links for exhibition, event, and schedule pages
- reject scripts, images, PDFs, and other non-HTML assets

Dynamic scraping is an explicit operation boundary. `RenderPage` uses a browser
runtime through CNCF ToolchainRunner; `FetchPage` never switches to dynamic
rendering implicitly.

`RenderPageRequest` contains a required URL plus optional wait mode, CSS
selector, browser User-Agent, browser identity profile, timeout, and
visible-text limit. `RenderPageResult` contains the
requested and final URLs, status, title, normalized visible text, same-origin
links, sensitive rendered HTML, engine, browser, and rendered timestamp.

## Public Model

- `ScrapedPage`: fetched page snapshot metadata.
- `FetchPage`: command boundary for fetching one page.
- `RenderPage`: command boundary for explicitly rendering one page with a
  browser runtime.
- `ExtractEvents`: query boundary for future reusable event extraction.

The public consumer surface is the Cozy-generated
`org.simplemodeling.textus.scraper.api.TextusScraperApi`. Its `FetchPage`,
`RenderPage`, `NavigateSite`, and `ExtractEvents` operations execute through the
canonical CNCF component operation path. Consumers must not import
`org.simplemodeling.textus.scraper.impl`; that package remains internal to the
CAR implementation.

## Design Rules

- Fetching uses CNCF `UnitOfWorkOp.HttpGet`; no direct Java HTTP client is used.
- Static parsing uses JSoup directly.
- Dynamic rendering is a separate operation, not a hidden fallback inside
  static scraping.
- `RenderPage` accepts only provider-neutral wait, selector, User-Agent,
  browser identity profile, timeout, and text limit controls. Playwright,
  Chromium, Docker, and process details remain
  implementation concerns.
- `standard` applies the User-Agent literally and does not alter browser
  automation disclosure. `reviewed_site_compatibility` is an explicit opt-in
  for a reviewed source that also needs coherent Chromium client hints and
  reduced automation disclosure. Callers do not set raw browser process flags
  or request headers.
- Rendered HTML is sensitive and must not be included in CallTree metadata.
- Application-specific domain mapping remains in application CARs.

## Runtime Assembly

Static operations require only the Textus Scraper CAR. `RenderPage` additionally
requires one installed CNCF `ToolchainRunner` SPI provider. The standard
provider is `textus-toolchain-runner`, whose Playwright command runs inside the
Textus toolchain image.

```text
application component
  -> TextusScraperApi.RenderPage
  -> Textus Scraper operation
  -> ToolchainRunner.renderWebPage
  -> Playwright/Chromium provider
```

The component operation receives and propagates CNCF `ExecutionContext`.
CallTree records the component operation, SPI boundary, provider component,
browser engine, and tool execution. Rendered HTML is redacted; cookies,
credentials, request headers, and raw browser payloads are not emitted as trace
attributes.

Missing ToolchainRunner fails `RenderPage` deterministically with service
unavailable while static operations remain usable. Browser/provider failures
remain structured failures and do not trigger hidden static fallback.

## Application Use

Applications consume the generated `TextusScraperApi`, not implementation
classes. ArtScene is the initial browser-backed driver: its Yamanashi official
profile explicitly selects browser transport while all ordinary official
profiles continue to use `FetchPage`.
