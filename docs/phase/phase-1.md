# Textus Scraper Phase 1

## Goal

Create the initial CAR and reusable static scraping foundation needed by ArtScene.

## Stage 1A: Static Scraping Baseline

- [x] Create the `textus-scraper` CAR scaffold.
- [x] Add a JSoup-based static page extractor.
- [x] Add a CNCF HTTP DSL source loader.
- [x] Add same-origin source navigation for exhibition/event/schedule links.
- [x] Wire ArtScene to consume the static scraping foundation.
- [x] Publish `FetchPage` and `NavigateSite` through the generated
  `TextusScraperApi` component contract.
- [x] Remove ArtScene production dependencies on the scraper implementation
  package.
- [x] Validate generation, compile, tests, and CAR lint.

## Later Work

- Dynamic scraping API backed by Playwright. This remains deferred after the
  static component API integration.
- Reusable event extraction profiles.

## Validation Notes

- 2026-07-10: `sbt --batch cozyGenerate`, `sbt --batch test`, `sbt --batch publishLocal`, CAR lint, and `git diff --check` passed for `textus-scraper`.
- 2026-07-10: ArtScene compiles and its full test suite passes while consuming `textus-scraper` static scraping primitives.
