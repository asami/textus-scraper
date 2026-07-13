# Textus Scraper CAR Specification

## Purpose

Textus Scraper provides reusable scraping primitives for Textus/CNCF CARs. It
centralizes static HTML fetching, dynamic browser rendering, DOM extraction,
visible text extraction, same-site source navigation, and rule-based record
extraction so application CARs do not duplicate low-level scraping behavior.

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
- `SelectDomElements`: bounded low-level DOM selection projected as CNCF
  `Record` values.
- `ExtractRecords`: high-level typed rule boundary returning CNCF `Record`
  values and diagnostics.
- `ExtractEvents`: current event-oriented extraction boundary.

The public consumer surface is the Cozy-generated
`org.simplemodeling.textus.scraper.api.TextusScraperApi`. Its `FetchPage`,
`RenderPage`, `NavigateSite`, and `ExtractEvents` operations execute through the
canonical CNCF component operation path. Consumers must not import
`org.simplemodeling.textus.scraper.impl`; that package remains internal to the
CAR implementation.

## Phase 5.5 Extraction Contract

The ArtScene migration adds one extraction stack without introducing a second
event-specific parser:

```text
SelectDomElements
  -> bounded low-level DOM selection and projection

ExtractRecords
  -> generic rule, normalization, filtering, merge, deduplication,
     provenance, and diagnostic engine

ExtractEvents
  -> typed event facade over ExtractRecords
```

`SelectDomElements` is intended for driver development, unusual page shapes,
and temporary high-level capability gaps. It returns generated envelopes whose
element payloads are CNCF `Record` values; JSoup `Document` and `Element` never
cross the component boundary.

`ExtractRecords` is the normal high-level production operation. It accepts
inline or named extraction rules and returns generic `Record` values plus
field-level provenance and structured diagnostics. Its rule vocabulary covers
selector fallback, field-source precedence, text/URL/attribute projection,
normalization pipelines, record filters, linked-detail merge, and generic
deduplication.

`ExtractEvents` resolves or constructs an event extraction rule, invokes the
same `ExtractRecords` engine, validates the fixed event fields, and converts
accepted records into `ScrapedEvent`. Existing selector-oriented requests are
compatibility input translated into an inline rule. `ExtractEvents` must not
keep an independent parser or normalization path.

The CML types and executable contract specs for `SelectDomElements` and
`ExtractRecords` are part of the current CAR. The initial `ExtractRecords`
implementation supports inline rules, selector fallback/union, required field
selection, text/attribute/resolved-URL sources, generic deduplication, the
documented initial normalization vocabulary, and the documented initial record
filters. It also supports bounded same-origin static linked-detail acquisition,
declared parent/detail field precedence, and partial-failure diagnostics. Named
rules resolve from component configuration and packaged CAR resources. Further
normalization and filter vocabulary remains additive work.

### Record Wire Model

CML provides the built-in datatype `record`, generated as
`org.goldenport.record.Record`. Its multiplicities follow the ordinary CML
contract:

```text
record 1  -> Record
record ?  -> Option[Record]
record +  -> NonEmptyVector[Record]
record *  -> Vector[Record]
```

Generic extraction results use `record` directly. Typed CML values remain the
contract for rules, diagnostics, and domain-specific facades. JSoup, DOM,
Playwright, and parser implementation types remain private.

The minimum `SelectDomElements` wire model is:

```text
SelectDomElementsRequest
  body: ScrapedHtml
  base_url: ScrapeUrl ?
  selector: CssSelector
  projections: DomProjection *
  offset: int ?
  limit: int ?

DomProjection
  field_name: ScrapedFieldName
  source: DomProjectionSource
  selector: CssSelector ?
  attribute_name: HtmlAttributeName ?
  stop_selector: CssSelector ?
  max_elements: int ?
  max_chars: int ?

SelectDomElementsResult extends OperationResult
  elements: record *
  diagnostics: ScrapeDiagnostic *
```

`DomProjectionSource` initially contains `text`, `own_text`, `html`,
`attribute`, `resolved_url`, `nested_text`, `nested_attribute`, `page_title`,
`following_siblings_text`, and `json_ld_text`.

The minimum `ExtractRecords` wire model is:

```text
ExtractRecordsRequest
  body: ScrapedHtml
  base_url: ScrapeUrl ?
  inline_rule: ExtractionRule ?
  rule_name: ExtractionRuleName ?
  rule_version: ExtractionRuleVersion ?
  context: record ?
  offset: int ?
  limit: int ?

ExtractionRule
  name: ExtractionRuleName ?
  version: ExtractionRuleVersion ?
  record_selectors: CssSelector *
  selector_policy: RecordSelectorPolicy
  fields: ExtractionFieldRule *
  filters: RecordFilterRule *
  deduplicate_fields: ScrapedFieldName *
  linked_detail: LinkedDetailRule ?

LinkedDetailRule
  link_field: ScrapedFieldName
  record_selectors: CssSelector *
  selector_policy: RecordSelectorPolicy
  fields: ExtractionFieldRule *
  filters: RecordFilterRule *
  merge_policy: detail_overrides | parent_overrides
  max_pages: int ?
  allowed_path_prefixes: ScrapedFieldValue *

ExtractionFieldRule
  name: ScrapedFieldName
  required: boolean ?
  candidates: FieldSourceRule *
  normalizers: NormalizationRule *

FieldSourceRule
  source: FieldSourceKind
  selector: CssSelector ?
  attribute_name: HtmlAttributeName ?
  reference_field: ScrapedFieldName ?
  constant_value: ScrapedFieldValue ?
  parameters: RuleParameter *

NormalizationRule
  kind: NormalizationKind
  parameters: RuleParameter *

ExtractRecordsResult extends OperationResult
  records: record *
  diagnostics: ScrapeDiagnostic *
  field_provenance: record *
  rejected_field_provenance: record *
  effective_rule_name: ExtractionRuleName ?
  effective_rule_version: ExtractionRuleVersion ?
```

`FieldSourceKind` includes the element-scoped text, own-text, HTML, attribute,
and resolved-URL sources plus page title, constant, reference-field,
`following_siblings_text`, and `json_ld_text`. `following_siblings_text` joins
text after the selected record element and accepts optional `stop_selector`,
`max_elements`, and `max_chars` parameters. `json_ld_text` reads bounded
page-global JSON-LD script text and accepts optional `max_elements`,
`max_chars`, `schema_type`, and `path` parameters; its selector defaults to
`script[type=application/ld+json]`. Without `path`, the source preserves the
bounded JSON text for compatibility. With `path`, it parses root objects,
arrays, and `@graph`, optionally retains only objects whose `@type` matches
`schema_type`, and projects the dot-separated scalar path as text.

Rule parameters are typed name/value pairs rather than unstructured maps.
Each sensitive `field_provenance` record describes one field in one returned
record with this stable baseline shape:

```text
record_index: int
field_name: string
source_kind: string
selector: string ?
attribute_name: string ?
reference_field: string ?
raw_value: any
normalized_value: any ?
normalizers: string *
origin: parent | linked_detail
source_url: string ?
i18n_profile: string ?
locale: string ?
i18n_transforms: string *
```

`raw_value` is the selected and bounded DOM value after HTML text compaction
but before CNCF I18N and scraper normalizers. `normalized_value` is the final
field value placed in the returned record. Provenance is emitted only for
records surviving required-field rejection, configured filters, deduplication,
offset, and limit; `record_index` therefore indexes the returned `records`
vector. Linked-detail provenance uses `origin = linked_detail` and identifies
the fetched detail page with `source_url`.

Each sensitive `rejected_field_provenance` record describes a selected field
from a record rejected by a required-field rule or configured filter. It uses
the same field/source/normalization keys as accepted provenance, but replaces
`record_index` with the zero-based `source_record_index` and adds
`rejection_kinds: string *`. Deduplication and offset/limit window omission do
not create rejected provenance. Normalization follows the layered contract
defined below; detailed field validation belongs to executable contract specs.

The baseline extraction diagnostic kinds are stable machine-facing values:

- `no_match`: a record selector or low-level selector matched no elements;
- `field_missing`: a required field had no selected or normalized value;
- `record_rejected`: a configured record filter excluded the record;
- `limit_reached`: the result window omitted otherwise available records.

Invalid rules, selectors, and normalizers fail the operation through
`Consequence` rather than being downgraded to result diagnostics.

`linked_detail` is an explicit static acquisition step inside `ExtractRecords`.
It resolves the configured link field against `base_url`, accepts only the same
HTTP(S) origin and configured raw path prefixes, and loads at most eight unique
pages. It never escalates to `RenderPage`. Detail selectors, fields,
normalizers, and filters use the same engine as the parent record.
`detail_overrides` replaces matching parent fields; `parent_overrides` fills
only fields absent from the parent. Network, source, empty-detail, and page
limit failures preserve the parent and emit diagnostics with `source_url` and
the zero-based parent `record_index`. A linked page may yield multiple accepted
detail records. In that case `ExtractRecords` emits one merged record per
detail record, so one annual schedule link can expand into several events.
Cached linked pages retain the same fan-out behavior for every parent that
references them.

`NavigateSite` preserves partial source-navigation success. A failed page is
reported in `failures` as `network_error`, `source_error`, or `parse_error`,
while successfully loaded context pages remain in `pages`. Failure messages
may identify the requested URL and bounded transport/status information, but
must not copy source HTML or response bodies. `FetchPage` and `RenderPage`
operation-wide failures continue through `Consequence`.

`RenderPage` preserves missing-provider, provider, input-validation, and empty
rendered-document failures through the generated operation boundary. It does
not convert those operation-wide failures into successful diagnostic records,
and invalid input is rejected before invoking the browser provider.

### Layered Normalization

Normalization executes in this order:

1. CNCF I18N profile `display-safe-v1` canonicalizes locale-sensitive display
   text according to the CNCF I18N Text Normalization specification.
2. Textus Scraper normalization applies extraction-oriented rules such as
   regex extraction/replacement, stop-word removal, alias maps, URL resolution,
   empty-to-null, and date/date-range parsing.
3. The consuming application applies domain policy. ArtScene selects official
   exhibition titles for the facility locale, rejects non-exhibition notices,
   resolves exhibition-specific aliases, and validates periods.

Textus Scraper must use the CNCF I18N service instead of maintaining a parallel
Unicode, width, locale, or comparison-key implementation. It may retain raw
source text and add scraper-specific normalized values and provenance. ArtScene
must not repeat generic I18N or scraper normalization merely to compensate for
missing lower-layer behavior.

The locale comes from the request context when supplied and otherwise from the
CNCF `ExecutionContext`. Every normalized field records the effective locale,
profile identifier, and transformations applied when diagnostics are enabled.
The authoritative profile behavior is
`cloud-native-component-framework/docs/spec/i18n-text-normalization.md`; Textus
Scraper does not redefine it. The CNCF normalization API is a prerequisite for
the implementation stage. Current display-oriented `I18n*` values and locale
formatting alone do not satisfy this canonicalization contract.

The first stable scraper-specific normalization vocabulary is:

- `remove_stop_words`: requires one or more `RuleParameter` entries named
  `value`; canonicalizes each value through the CNCF display-safe profile,
  removes each literal value in declaration order, then reapplies the profile
  to canonicalize whitespace introduced by removal;
- `replace_literal`: requires exactly one `from` and one `to` parameter,
  canonicalizes both through the CNCF display-safe profile, replaces every
  literal `from` occurrence, and reapplies display-safe normalization; `from`
  must remain non-empty after canonicalization while `to` may be empty;
- `lowercase` and `uppercase`: accept no parameters and apply
  locale-independent Unicode case conversion with `Locale.ROOT`; non-cased
  text such as Japanese titles remains unchanged;
- `alias_map`: accepts one or more ordered `from` and `to` parameter pairs,
  canonicalizes both sides through the CNCF display-safe profile, and replaces
  the complete field value on the first exact canonical match; the nth `from`
  parameter maps to the nth `to` parameter regardless of how the two parameter
  names are interleaved; canonical keys must be non-empty and unique, and
  canonical replacement values must be non-empty;
- `remove_prefixes` and `remove_suffixes`: require one or more ordered `value`
  parameters, canonicalize each value through the CNCF display-safe profile,
  and remove each literal only when it matches the current field edge;
  display-safe normalization runs after every removal so chained labels are
  evaluated predictably;
- `parse_iso_date`: accepts no parameters and converts an ISO `YYYY-MM-DD` or
  ISO date-time value into the canonical `YYYY-MM-DD` calendar date; malformed
  source values fail without copying the source text into diagnostics;
- `parse_date`: accepts no parameters and auto-detects ISO, year-first numeric,
  Japanese Gregorian/era, and English month-first/day-first calendar dates;
  localized month names use the effective extraction locale; yearless Japanese
  and English dates resolve to their nearest non-past occurrence using the
  effective reference date;
- `parse_datetime`: accepts no parameters and auto-detects ISO offset/zoned or
  local date-times, RFC 1123 values, Japanese and English local date-times, and
  ten-digit epoch seconds or thirteen-digit epoch milliseconds; local values
  use the effective extraction timezone and emit canonical ISO offset text;
- `parse_date_range_start` and `parse_date_range_end`: accept no parameters,
  parse Japanese, year-first numeric, or English date ranges, and project the
  canonical start or end date; an omitted end year follows the start year and
  advances across New Year when the end month/day precedes the start; two
  complete numeric dates separated only by whitespace and optional English
  weekday labels are also treated as a range;
- `empty_to_null`: converts an empty canonical string to a missing field value.

Normalizers execute in declaration order. A missing required parameter, an
unknown normalization kind, or application to a non-text value is a structured
rule failure. If normalization removes a required field value, the record is
rejected through the existing required-field diagnostic. Date detection is
deliberately conservative: impossible dates and ambiguous year-last numeric
forms such as `07/08/2026` fail instead of selecting an unstated month/day
ordering. Named/configured alias dictionaries and regex normalizers remain
outside this initial vocabulary.

The stable text record-filter vocabulary is `exclude_exact`, `exclude_prefix`,
`exclude_contains`, and `include_prefix`. All require a non-empty `field_name`
and primary `value`, and run after field normalization but before deduplication
and result paging. Repeated `value` parameters add ordered alternatives; any
other parameter name is invalid. Text filter values are canonicalized with
CNCF `display-safe-v1` using the effective execution locale. Exclusion rules
remove a record on an exact match, literal prefix match, or literal containment
match according to their kind. `include_prefix` removes records whose field is
absent or does not start with the literal canonical prefix. For
collection-valued fields, exclusion rules reject when any element matches,
while inclusion rules retain when any element matches. Every rejection emits a
`rejected` diagnostic for the field without copying its value into the
diagnostic message. Invalid or unknown filter definitions fail before DOM
record extraction. Regex matching is deliberately outside this vocabulary.

The initial URL-specific vocabulary is `include_url_host` and
`exclude_url_host`. Their value is one DNS host without a scheme, port, path,
or query. Comparison uses an IDN ASCII, case-insensitive, trailing-dot-free
canonical host and requires an exact host match; subdomains do not match their
parent automatically. Inclusion rejects absent, invalid, or nonmatching URL
fields. Exclusion rejects when any URL field has a configured host. Repeated
`value` parameters provide additional accepted or rejected hosts. URL path,
regex, length, and date-range filters remain later vocabulary.

`include_url_path_prefix` and `exclude_url_path_prefix` compare an absolute URL
field's raw path with one literal prefix. The rule value must start with `/` and
must not contain a scheme, authority, query, or fragment. Host and query values
do not participate in the comparison. Percent-encoding equivalence,
path-segment boundaries, regex, length, and date-range filters remain later
vocabulary. Repeated `value` parameters provide additional path prefixes.

`include_length` retains a record when at least one value of its required
`field_name` has a Unicode code-point length within the configured inclusive
range. It accepts one optional non-negative integer `min` parameter and one
optional non-negative integer `max` parameter, requires at least one bound, and
requires `min <= max` when both are present. It does not accept the filter's
primary `value`. A missing field or a field with no in-range value is rejected
with the standard field-scoped diagnostic.

### Rule Resolution and Precedence

`ExtractRecordsRequest` selects exactly one rule source:

1. `inline_rule`;
2. otherwise `rule_name` with optional `rule_version`;
3. otherwise the request fails with `invalid_rule`.

Supplying both `inline_rule` and `rule_name` is invalid. Textus Scraper does not
merge the two sources.

A named rule resolves in this order:

1. the selected Textus Scraper component instance's configured rule set;
2. packaged named rules bundled in the Textus Scraper CAR.

An exact `rule_version` must match. Without a version, the configured default
version for that name is selected. Rules are fully expanded and immutable in
the initial contract; inheritance and partial overlay are deferred.

Assembly/test configuration may replace a component instance's configured
rule set through normal CNCF component configuration. Request-level scalar
parameters do not mutate named rules. Runtime context such as locale, timezone,
and reference date is supplied through `context` and can be referenced
only by allowlisted rule sources or normalizers.

The component configuration key is `textus.scraper.extraction-rules`. Its
value is a JSON object with a `rules` array. Every entry is a complete immutable
`ExtractionRule` plus required `name` and `version` and optional Boolean
`default`. Duplicate name/version entries and multiple defaults for one name
are invalid. An exact configured rule wins over a packaged rule. Without an
explicit request version, the configured default wins, followed by the
packaged default. The CAR packages `generic-event` version `1` as the initial
default event rule.

The initial `ExtractRecords.context` contract accepts only `locale`, `timezone`,
and `reference_date`. `locale` is a BCP 47 language tag and overrides the CNCF
execution locale for display-safe normalization. `timezone` is an IANA zone id.
`reference_date` accepts an ISO `YYYY-MM-DD` value or an ISO date-time beginning
with that date. Unknown keys and malformed values fail before HTML extraction.
Timezone and reference date are resolved into the extraction context for date
normalizers; accepting them does not by itself infer or rewrite a date field.

`ExtractEvents` compatibility selectors are translated into a complete inline
event rule inside Textus Scraper. This compatibility translation is not subject
to the external inline-rule permission because it is framework-owned, bounded,
and uses the same `ExtractRecords` engine. The selectors identify repeated event
records. The compatibility rule reads a title from common semantic title
elements, reads one date-range field from `.period`, `.date`, or
`[data-period]`, normalizes both period boundaries through the flexible date
parser, and optionally resolves the first link and description. When selectors
are omitted, the bounded defaults are `article.event`, `article.exhibition`,
`.event`, and `.exhibition` in first-non-empty order. `body` is parsed directly
with optional `url` as its base; when `body` is absent, `url` is fetched through
the CNCF HTTP DSL. `ExtractEventsResult.diagnostics` is the unchanged diagnostic
vector from `ExtractRecords`.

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
- Consumers use high-level extraction first. Repeated low-level workarounds are
  promoted into reusable rule projections, transforms, filters, or merge
  policies instead of being copied into application CARs.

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
