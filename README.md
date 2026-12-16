# Textus Scraper

Textus Scraper is a reusable CNCF CAR for static HTML extraction and explicit
browser-backed page rendering.

Component:
- artifact: `textus-scraper`
- package: `org.simplemodeling.textus.scraper`
- version: `0.1.3-SNAPSHOT`

## Manual

The canonical component manual is packaged in the CAR and served by CNCF:

```text
/man/textus-scraper
/man/textus-scraper/user-guide.html
/man/textus-scraper/user-guide.md
```

Generated CML/component help remains separate at `/help/textus-scraper`.

## Operations

- `FetchPage`: static HTTP fetch through the CNCF internal HTTP DSL.
- `NavigateSite`: bounded static navigation through same-origin candidates.
- `RenderPage`: explicit browser-backed rendering through ToolchainRunner.
- `ExtractEvents`: structured event extraction boundary.

`RenderPage` never runs as an implicit fallback from static operations. A
deployment using it must assemble `textus-scraper` with a ToolchainRunner SPI
provider such as `textus-toolchain-runner`.

## Development

```sh
sbt --batch testAdmission
sbt --batch test
sbt --batch cozyBuildCar
./scripts/check-phase2-ds06-playwright-render.sh
```

`testAdmission` runs the component factory and public API smoke tests without
external services. Both cases are also part of `sbt test`.

Generated Scala sources are written under
`target/scala-3.3.8/src_managed/main`.
