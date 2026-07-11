# Textus Scraper CAR Specification

## Purpose

Textus Scraper provides reusable scraping primitives for Textus/CNCF CARs. It centralizes static HTML fetching, visible text extraction, same-site source navigation, and future dynamic browser scraping so application CARs do not duplicate low-level scraping behavior.

## Scope

The initial implementation supports static scraping only:

- fetch HTML through the CNCF internal HTTP DSL
- parse HTML with JSoup
- extract visible page text and page titles
- identify same-origin candidate links for exhibition, event, and schedule pages
- reject scripts, images, PDFs, and other non-HTML assets

Dynamic scraping is intentionally a later API surface and is expected to use Playwright.

## Public Model

- `ScrapedPage`: fetched page snapshot metadata.
- `FetchPage`: command boundary for fetching one page.
- `ExtractEvents`: query boundary for future reusable event extraction.

The public consumer surface is the Cozy-generated
`org.simplemodeling.textus.scraper.api.TextusScraperApi`. Its `FetchPage`,
`NavigateSite`, and `ExtractEvents` operations execute through the canonical
CNCF component operation path. Consumers must not import
`org.simplemodeling.textus.scraper.impl`; that package remains internal to the
CAR implementation.

## Design Rules

- Fetching uses CNCF `UnitOfWorkOp.HttpGet`; no direct Java HTTP client is used.
- Static parsing uses JSoup directly.
- Dynamic rendering will be a separate operation or provider profile, not a
  hidden fallback inside static scraping.
- Application-specific domain mapping remains in application CARs.
