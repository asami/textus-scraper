# Textus Scraper Component Manual

Textus Scraper provides static HTML extraction and explicit browser-backed page
rendering to CNCF components.

## Document Routes

- `/man/textus-scraper`
- `/man/textus-scraper/user-guide.html`
- `/man/textus-scraper/user-guide.md`
- `/help/textus-scraper` for generated CML/component help

This manual is the human-authored operational guide packaged with the CAR. The
CML source at `src/main/cozy/textus-scraper.cml` remains the generated operation
contract.

## Operations

### FetchPage

Fetches one HTML page through the CNCF internal HTTP DSL and returns normalized
title, visible text, sensitive source HTML, and same-origin links. It does not
execute JavaScript.

### NavigateSite

Traverses a bounded set of same-origin candidate pages through static HTTP. It
does not invoke a browser.

### RenderPage

Renders one page through the CNCF ToolchainRunner SPI and normalizes the
resulting DOM through the same JSoup path as static scraping.

```sh
cncf . command scraper.scraping.render-page \
  --url https://example.org/application \
  --wait_until networkidle \
  --wait_for_selector '#application' \
  --timeout_seconds 30
```

Supported wait modes are `load`, `domcontentloaded`, and `networkidle`.
`RenderPage` is explicit: `FetchPage` and `NavigateSite` never fall back to it.

### SelectDomElements

Selects a bounded set of elements from supplied HTML and projects text,
own-text, HTML, attributes, resolved URLs, nested values, page title, following
sibling text, or JSON-LD into CNCF `Record` values. JSoup types remain internal
to Textus Scraper.

### ExtractRecords

Extracts generic CNCF `Record` values through a typed inline rule. The current
baseline supports record selector fallback/union, required fields, ordered
field sources, resolved URLs, deduplication, CNCF `display-safe-v1`, ordered
`remove_stop_words`, `replace_literal`, `lowercase`, `uppercase`, `alias_map`,
`remove_prefixes`, `remove_suffixes`, and `empty_to_null`. Stop words use
repeated display-safe `value` parameters. Literal replacement uses exactly one
`from` and one `to` parameter. Case conversion is parameterless and uses
locale-independent Unicode semantics. Alias maps use matching ordered `from`
and `to` parameters for exact canonical name replacement: the nth `from` maps
to the nth `to` even when parameter names are interleaved. Edge-removal rules
use ordered display-safe `value` parameters. Prefix and suffix values are
removed only from the current field edge. The `exclude_exact` and
`exclude_prefix` record filters reject a normalized exact field value or
literal prefix.
`include_prefix` retains only records whose field starts with its normalized
literal prefix. All rejected records retain a diagnostic. `include_url_host`
and `exclude_url_host` compare
resolved URLs with one exact canonical DNS host. `include_url_path_prefix` and
`exclude_url_path_prefix` compare the raw path with one literal prefix. Filter
rules may add ordered OR alternatives through repeated `value` parameters.
Other parameter names fail explicitly. Named rule resolution, other
normalizers, other filters, and linked-detail merge are not yet available.

`include_length` retains a record when any value of the selected field has an
inclusive Unicode code-point length between optional non-negative `min` and
`max` parameters. At least one bound is required.

### ExtractEvents

Provides the structured event extraction boundary. Application-specific domain
validation and persistence remain in the calling component.

## Assembly

Static scraping needs only `textus-scraper`. Browser-backed rendering also
needs a ToolchainRunner provider, normally `textus-toolchain-runner`:

```yaml
components:
  - name: textus-scraper
    version: 0.1.0-SNAPSHOT
  - name: textus-toolchain-runner
    version: 0.2.0-SNAPSHOT
```

The provider CAR is resolved from the normal CNCF component repositories. Do
not flatten provider implementation classes into the application classpath.

## Security and Observability

- Rendered and static HTML bodies are sensitive operation output.
- CallTree records the operation, ToolchainRunner SPI call, provider, engine,
  browser, and internal shell unit of work.
- Rendered HTML, cookies, credentials, request headers, and raw browser payloads
  are not recorded as trace attributes.
- A missing ToolchainRunner fails only `RenderPage` with a structured service
  unavailable result.

## Component Development

Consume `org.simplemodeling.textus.scraper.api.TextusScraperApi` through the
generated socket. Do not import `org.simplemodeling.textus.scraper.impl`.

Browser execution belongs to ToolchainRunner. Application components retain
their own domain parsing, validation, source identity, and persistence rules.
