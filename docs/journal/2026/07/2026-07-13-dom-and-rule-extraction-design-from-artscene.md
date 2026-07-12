# DOM and Rule Extraction Design Derived from ArtScene

Date: 2026-07-13

Status: design journal

## Context

ArtScene is the first substantial consumer of Textus Scraper. It currently uses
Textus Scraper for static page retrieval, bounded navigation, and dynamic page
rendering, but still parses official museum HTML directly with JSoup.

The ArtScene provider implementation has grown into a useful requirements set:

- approximately fifty facility profiles;
- broad and facility-specific CSS selectors;
- title selection from nested elements, page titles, and text prefixes;
- official-language and English title extraction;
- links resolved against the source page and filtered by path;
- linked detail-page retrieval;
- sibling traversal from headings to the next heading;
- JSON-LD extraction;
- date extraction from text, `time[datetime]`, epoch attributes, and Japanese
  and English date ranges;
- cross-year inference where an omitted start year must be inferred from the
  end date;
- stop-word removal, excluded-title checks, whitespace and full-width
  normalization;
- source-record deduplication and selection of the better detail identity;
- static and browser-rendered source acquisition.

These are not all ArtScene domain rules. DOM access, selector execution,
generic field extraction, normalization, and extraction diagnostics are
reusable scraping mechanics and should move to Textus Scraper. ArtScene should
retain exhibition-specific interpretation, source precedence, identity policy,
and persistence.

This journal proposes the Textus Scraper capabilities required by that
migration. It is design input, not yet the normative CAR specification.

## Current Gap

Textus Scraper currently exposes:

- `FetchPage` for static retrieval;
- `RenderPage` for explicit dynamic rendering;
- `NavigateSite` for bounded same-origin navigation;
- `ExtractEvents` for a narrow event-oriented extraction result.

The missing middle is a reusable extraction boundary. `FetchPage` and
`RenderPage` return HTML, but a consumer still needs JSoup to turn that HTML
into structured fields. `ExtractEvents` is too domain-shaped and too limited to
represent the selector fallback, field precedence, normalization, linked-page,
and diagnostic behavior required by ArtScene.

The desired capability has two layers:

```text
HTML
  -> low-level DOM selection
  -> generic element/field values

HTML + extraction rule
  -> high-level record extraction
  -> normalized generic Records + diagnostics
```

No JSoup `Document` or `Element` type should cross the component boundary.

## Design Principles

### Component Boundary First

Consumers use the assembled `TextusScraperApi`. They do not import classes from
`textus-scraper.impl` or rely on JSoup being transitively present in the CAR.

### Static and Dynamic Acquisition Stay Separate

`FetchPage` and `RenderPage` remain separate operations. A higher-level workflow
may select one through an explicit rule, but static extraction must never start
a browser implicitly.

### Extraction Is Generic

Textus Scraper extracts records and normalized values. It must not know
`Facility`, `Exhibition`, `FetchedExhibition`, or `ExhibitionStatus`.

### Raw and Normalized Values Are Both Observable

Normalization must not erase evidence. Results should retain enough provenance
to explain the source selector, raw text, applied transforms, and normalization
warnings without returning the whole HTML body by default.

### Rules Are Declarative and Bounded

Rules use an allowlisted transform vocabulary. They do not execute arbitrary
Scala, JavaScript, shell, or expression-language code.

## Low-Level Operation: Select DOM Elements

### Purpose

Provide direct DOM-level extraction for consumers that know the page structure
but should not depend on JSoup.

Proposed operation name:

```text
SelectDomElements
```

Conceptual request:

```text
SelectDomElementsRequest
  body: ScrapedHtml
  base_url: ScrapeUrl ?
  selector: CssSelector
  projections: DomProjection *
  offset: int ?
  limit: int ?
```

`DomProjection` identifies the values returned for each selected element:

- `text`
- `own_text`
- `html`
- `attribute(name)`
- `resolved_url(attribute)`
- `nested_text(selector)`
- `nested_attribute(selector, name)`
- `page_title`

Conceptual result:

```text
SelectDomElementsResult
  elements: DomElementResult *
  diagnostics: ScrapeDiagnostic *

DomElementResult
  ordinal: int
  values: Record
```

The initial operation should support CSS selectors accepted by the underlying
DOM engine, including selector groups and `:has(...)` when supported by the
packaged JSoup version. Unsupported selectors return `invalid_selector`, not an
empty successful result.

### Required DOM Features From ArtScene

The ArtScene migration requires these low-level features:

- repeated element selection;
- nested selector evaluation relative to each selected element;
- text, own text, attribute, and absolute URL projection;
- page title projection;
- selector fallback groups;
- heading section traversal: collect following siblings until the next heading
  of equal or higher level;
- access to JSON-LD script text;
- deterministic document-order ordinals;
- offset and limit after selector evaluation;
- bounded output size for text and HTML projections.

Heading traversal can be represented as a bounded relation projection rather
than exposing a mutable DOM cursor:

```text
following_siblings_text(
  stop_selector = "h1, h2, h3",
  max_elements = 32,
  max_chars = 8000
)
```

## High-Level Operation: Extract Records by Rule

### Purpose

Apply a declarative extraction rule to HTML and return generic CNCF `Record`
values. This is the normal API for ArtScene facility profiles.

Proposed operation name:

```text
ExtractRecords
```

`ExtractEvents` is a compatibility-preserving typed facade over
`ExtractRecords`; event terminology does not constrain the generic core. It
must not maintain a separate parser or normalization path.

Conceptual request:

```text
ExtractRecordsRequest
  body: ScrapedHtml
  base_url: ScrapeUrl ?
  rule: ExtractionRule ?
  rule_name: ExtractionRuleName ?
  rule_version: ExtractionRuleVersion ?
  context: Record ?
  offset: int ?
  limit: int ?
```

Exactly one of inline `rule` or resolved `rule_name` should be used. Named rules
may come from packaged component resources or configured component-instance
rules. The result should record the effective rule name and version.

Conceptual result:

```text
ExtractRecordsResult
  records: Record *
  record_details: ExtractedRecordDetail *
  diagnostics: ScrapeDiagnostic *
  rule_name: ExtractionRuleName ?
  rule_version: ExtractionRuleVersion ?
```

`records` is the convenient CNCF boundary. `record_details` carries optional
field provenance and normalization information keyed by record ordinal.

### Decided Relationship With ExtractEvents

The operation relationship is fixed for this migration:

```text
ExtractEvents(request)
  -> resolve or construct event ExtractionRule
  -> ExtractRecords(rule)
  -> validate fixed event fields
  -> ScrapedEvent values
```

The fixed event fields are `title`, `period_start`, `period_end`, optional
`source_url`, and optional `description`. Existing
`ExtractEventsRequest.selectors` are translated into an inline rule so current
consumers remain compatible. Parsing, normalization, filtering, provenance,
and diagnostics come exclusively from `ExtractRecords`.

## Extraction Rule Model

### Record Selection

A rule defines ordered selector alternatives:

```yaml
record_selectors:
  - ".p-exhibitions-index-now__body"
  - ".p-exhibitions-index-next__body"
  - "article.exhibition-card"
fallback_policy: first_non_empty_selector
```

Required policies:

- `first_non_empty_selector`: use the first selector producing records;
- `union`: combine all selector results in document order;
- `fallback_union`: use preferred selectors, then generic selectors only when
  the preferred set is empty.

ArtScene currently needs all three patterns. Explicit fallback policy prevents
generic `article` or `li` selectors from silently introducing notices and
unrelated events.

### Field Extraction

Each output field has ordered candidate sources:

```yaml
fields:
  title:
    required: true
    candidates:
      - nested_text: "h2, h3, [class*=title]"
      - text_before_field: period
      - page_title: true
    transforms:
      - collapse_whitespace
      - remove_stop_words
      - trim
  source_url:
    candidates:
      - nested_resolved_url:
          selector: "a[href]"
          attribute: href
```

Candidate evaluation should support:

- first non-empty value;
- all values;
- distinct values;
- text before or after another extracted field;
- page-level fallback;
- constants and request-context values;
- nested JSON-LD property lookup.

### Record and Field Filters

Rules need declarative acceptance/rejection:

- required fields;
- exact excluded values after normalization;
- include/exclude regular expressions;
- accepted/rejected URL host and path prefixes;
- minimum and maximum text length;
- date-range requirement;
- reject record when all fields came only from page-global fallback;
- retain a diagnostic for rejected records.

This directly addresses ArtScene failures where headings such as
“開催中の展覧会”, generic museum names, or unrelated notices were interpreted as
exhibition titles.

### Deduplication

High-level extraction should provide generic deduplication keys:

```yaml
deduplicate_by:
  - source_url
  - [title, period_start, period_end]
prefer:
  - non_empty_source_url
  - detail_url
  - more_complete_record
```

The final ArtScene `source_identity` decision remains in ArtScene. Textus
Scraper only removes duplicate extraction candidates according to declared
fields.

## Normalization Pipeline

Normalization is a three-layer pipeline. Every transform is ordered and
records its input/output when diagnostics are enabled:

```text
CNCF I18N canonicalization
  -> Textus Scraper extraction/rule normalization
  -> consumer domain normalization (ArtScene)
```

CNCF owns locale-sensitive text canonicalization. Textus Scraper invokes that
standard contract before applying scraping rules and must not maintain a
parallel Unicode, width, script, whitespace, or comparison-key implementation.
ArtScene then applies exhibition policy such as facility-locale title choice,
domain aliases, notice rejection, and period validation.

### General Text Normalization

The default Japanese CNCF I18N profile performs display-safe transforms:

- Unicode NFC composition;
- full-width Latin letters to ASCII Latin letters;
- full-width decimal digits to ASCII decimal digits;
- half-width katakana, including voiced and semi-voiced mark combinations, to
  full-width katakana;
- Unicode spacing characters to ordinary space, outer trim, and repeated
  whitespace collapse;
- removal of byte-order marks and non-linguistic zero-width formatting.

Textus Scraper rules then provide extraction-specific transforms:

- HTML entity cleanup where DOM extraction has not already decoded it;
- regular-expression extract and replace;
- prefix/suffix removal;
- stop-word removal;
- empty-to-null.

Blanket NFKC, case folding, punctuation equivalence, kana transliteration,
kanji variant replacement, and alias replacement are not defaults for display
text. CNCF may expose lossy comparison-key profiles separately. Scraper rules
and ArtScene policy request narrower transforms explicitly. Comparison keys and
display values have different fidelity requirements.

### Name Variation Normalization

After CNCF I18N canonicalization, extraction-specific name normalization is
rule-driven:

```yaml
transforms:
  - remove_stop_words:
      values: ["開催中の展覧会", "次回の展覧会"]
  - alias_map:
      "国立新美術館": "国立新美術館"
      "The National Art Center, Tokyo": "国立新美術館"
```

Capabilities should include:

- alias maps supplied by rules or component configuration;
- exact and normalized excluded-name sets;
- locale-aware comparison settings;
- retention of original text alongside canonical text;
- optional extraction of multiple language variants into separate fields.

Determining which name is the official exhibition title for a facility locale
remains ArtScene policy. Textus Scraper supplies normalized candidates and
provenance.

### Date Normalization

Date normalization requires a reusable `NormalizeDate` / `NormalizeDateRange`
transform with explicit context:

```yaml
date_range:
  locale: ja-JP
  timezone: Asia/Tokyo
  reference_date: ${context.fetched_at}
  accepted_sources:
    - time_datetime
    - epoch_seconds
    - iso_text
    - japanese_range
    - english_range
  infer_missing_year: nearest_non_past_range
  allow_cross_year: true
```

Required input patterns derived from ArtScene:

- ISO `YYYY-MM-DD` and datetime prefixes;
- `time[datetime]` values;
- epoch-second attributes such as `data-amtime`;
- Japanese `YYYY年M月D日 - YYYY年M月D日`;
- Japanese ranges where the second year is omitted;
- English `Month D, YYYY - Month D, YYYY` with weekday text;
- numeric slash/dot/hyphen ranges;
- cross-year ranges where start year must be adjusted relative to end year;
- single-day values when a rule explicitly allows start=end.

The normalized result should include:

```text
raw_text
start: YYYY-MM-DD
end: YYYY-MM-DD
precision
inference_applied
warnings
```

Ambiguous dates must not be silently guessed. The rule chooses whether an
ambiguous record is rejected, returned with a warning, or retained as a partial
record.

## Page Acquisition and Workflow Composition

DOM and rule operations consume HTML. Reusable end-to-end workflows compose
acquisition explicitly:

```text
FetchPage -> ExtractRecords
RenderPage -> ExtractRecords
NavigateSite -> ExtractRecords for selected pages
```

A later convenience operation may be named `ScrapeRecords`, with an explicit
acquisition policy:

```yaml
acquisition:
  mode: static | dynamic
  wait_until: networkidle
  wait_for_selector: ".exhibition-list"
  browser_profile: reviewed_site_compatibility
navigation:
  max_depth: 1
  max_pages: 8
  same_origin: true
```

This operation must not use `auto` to silently escalate static retrieval to a
browser. Static and dynamic execution remain observable and independently
testable.

### Linked Detail Pages

ArtScene frequently extracts list-page links and then parses detail pages.
Textus Scraper should support a bounded linked-page rule:

- select links from each record;
- resolve against the page URL;
- restrict host and path;
- cap links and depth;
- fetch or render using an explicit acquisition mode;
- apply a named detail rule;
- merge detail fields into the parent record using declared precedence;
- report each failed linked page without losing successful records.

## Error and Diagnostic Contract

Proposed diagnostic kinds:

- `invalid_rule`
- `invalid_selector`
- `source_error`
- `network_error`
- `render_error`
- `no_match`
- `field_missing`
- `normalization_error`
- `ambiguous_value`
- `record_rejected`
- `limit_reached`

The operation conclusion distinguishes a failed operation from partial success.
For example, two valid records plus one rejected notice should be successful
with diagnostics, while an invalid selector should fail the operation.

Calltree should expose bounded metadata:

- scraper component instance;
- operation and acquisition mode;
- effective rule name/version;
- selectors attempted and matched counts;
- records accepted/rejected;
- normalization warning counts;
- linked pages attempted/succeeded/failed;
- browser profile when dynamic rendering is used.

Raw HTML and sensitive response bodies should not be placed in calltree by
default.

## Security and Resource Limits

Rules must be constrained by component configuration:

- allowed schemes and hosts;
- same-origin navigation policy;
- maximum HTML bytes;
- selector count and complexity limits;
- maximum selected elements and output records;
- maximum text/HTML projection length;
- maximum linked pages and depth;
- bounded regular-expression execution;
- no arbitrary script execution;
- dynamic rendering allowed only when explicitly configured.

## ArtScene Migration Mapping

### Direct Profile Migration

Most `OfficialMuseumProviderProfile` fields map naturally to extraction rules:

- `candidateSelectors` -> `record_selectors`;
- `titleSelectors` -> ordered `title.candidates`;
- `englishTitleSelectors` -> `english_title.candidates`;
- `titleStopWords` -> title normalization transforms;
- `excludedTitles` -> normalized record filters;
- detail/rejected/linked path prefixes -> URL filters and linked-page rules;
- `preferPageTitle` -> candidate precedence;
- `fallbackToGenericCandidates` -> selector fallback policy;
- `jsonLdBlogPosting` -> JSON-LD field source;
- `epochTimeRange` -> date normalization source;
- browser User-Agent/profile -> explicit `RenderPage` acquisition options.

### Specialized Parser Requirements

The existing NACT, MOMAT, museum.or.jp, and generic official providers reveal
additional reusable primitives:

- heading-to-section sibling traversal;
- facility-name/host matching inputs supplied through request context;
- date extraction before title cleanup;
- title extraction relative to the matched date text;
- fallback from list page to linked detail page;
- field merge precedence between list/detail/page-global values.

Facility matching and final exhibition acceptance remain ArtScene behavior,
but Textus Scraper should allow context values and generic filters to support
the extraction.

### What Must Remain in ArtScene

Do not move these responsibilities into Textus Scraper:

- provider order (`official_driver`, AI, `museum_or_jp`);
- facility master-data lookup;
- choice of official locale and display title;
- `FetchedExhibition` construction;
- stable exhibition source identity policy;
- current/upcoming/past business filtering;
- user status preservation;
- stale marking, persistence, and update counts;
- confidence semantics for AI-derived records.

## CML and Typed API Direction

The CML should expose both operations on the `Scraping` service:

```text
#### SelectDomElements

- type :: QUERY
- input :: SelectDomElementsRequest
- output :: SelectDomElementsResult

#### ExtractRecords

- type :: QUERY
- input :: ExtractRecordsRequest
- output :: ExtractRecordsResult
```

Generated `TextusScraperApi`, `TextusScraperSocket`, and
`TextusScraperSocketSet` should provide typed Scala methods. Generic extracted
payloads remain CNCF `Record`, while rule and diagnostic envelopes should use
generated typed values.

The low-level operation is useful for driver development and unusual pages.
The high-level operation is the normal production route and the basis for
reusable named rules.

## High-Level-First Consumer Policy

ArtScene official drivers are expected to exercise and improve Textus Scraper,
not merely replace JSoup calls with remote low-level DOM calls.

The selection order is:

```text
ExtractEvents
  -> when the fixed event result is sufficient

ExtractRecords
  -> normal official-driver route
  -> facility rule supplies selectors and normalization

SelectDomElements
  -> page-shape investigation, rule prototyping, or temporary capability gap
```

When a driver cannot be represented by `ExtractRecords`, first determine
whether the missing behavior is reusable. Repeated requirements such as sibling
sections, linked-detail merge, JSON-LD lookup, title candidate precedence, date
inference, or alias normalization should be implemented as Textus Scraper rule
features. Facility-specific selectors and vocabulary remain data in a rule;
their execution should not become ArtScene code.

A production low-level exception is acceptable only with:

- the affected facility/profile;
- the missing high-level capability;
- why immediate generalization would be unsafe;
- deterministic structured error behavior;
- a follow-up item to migrate the driver after the capability is available.

This policy makes ArtScene a practical product driver for Textus Scraper. The
success metric is not only removal of the JSoup dependency; it is that real
facility requirements expand the reusable high-level extraction vocabulary.

## Test Strategy

### Textus Scraper Specs

- CSS selector and nested projection fixtures;
- invalid selector and output-limit behavior;
- heading sibling traversal;
- JSON-LD extraction;
- field candidate precedence and selector fallback policies;
- Japanese and English date ranges;
- omitted-year and cross-year inference;
- epoch and `time[datetime]` date sources;
- name aliases, stop words, exclusions, and raw/canonical retention;
- linked-detail merge and partial failure;
- static operation without ToolchainRunner;
- dynamic operation through a fake ToolchainRunner SPI.

### ArtScene Differential Specs

Before deleting each JSoup path, run the old and new implementations against
the same deterministic fixture and compare normalized candidate fields. The
comparison should cover title variants, dates, source URLs, descriptions, and
record counts.

After migration, ArtScene specs must exercise only `TextusScraperApi` fakes or
assembled Textus Scraper instances. No test should need a JSoup `Document` or
`Element`.

### Practical Smoke

Use ArtScene as the cross-CAR smoke:

- static official facility;
- linked-detail facility;
- JSON-LD facility;
- Japanese and English title facility;
- epoch-date facility;
- Yamanashi dynamic facility;
- unrelated-notice rejection;
- no-record structured error.

Verify command, automatic REST, Web candidates, update results, and timeline
against one datastore.

## Proposed Delivery Order

1. Add `SelectDomElements` and its typed result/diagnostics.
2. Add generic `ExtractionRule` and `ExtractRecords` with text/url projections.
3. Reimplement `ExtractEvents` as a typed facade over `ExtractRecords` and keep
   selector compatibility through inline-rule translation.
4. Add normalization pipelines, beginning with whitespace, names, and date
   ranges used by ArtScene.
5. Add linked-detail and JSON-LD rule sources.
6. Classify all ArtScene profiles by `ExtractEvents`, `ExtractRecords`, or
   temporary low-level capability gap.
7. Implement reusable high-level features for repeated capability gaps.
8. Migrate generic `OfficialMuseumProviderProfile` drivers.
9. Migrate NACT, MOMAT, museum.or.jp, and other specialized paths where the
   primitives are sufficient.
10. Migrate the Yamanashi dynamic route using `RenderPage -> ExtractRecords`.
11. Remove ArtScene JSoup imports and dependency.
12. Run deterministic cross-CAR and reviewed live ArtScene smoke checks.

## Acceptance Criteria

- Textus Scraper exposes low-level DOM selection and high-level rule extraction
  through component operations and typed APIs.
- Date and name normalization are declarative, ordered, diagnosable, and retain
  raw values.
- Static and dynamic acquisition remain explicit and independently usable.
- ArtScene official drivers no longer import JSoup or Textus Scraper
  implementation classes.
- ArtScene maps generic extraction records into exhibition-domain values without
  moving persistence or status policy into Textus Scraper.
- Representative ArtScene fixtures produce equivalent or intentionally
  improved records after migration.
- Linked-page, JSON-LD, locale/title, date, and dynamic-rendering scenarios are
  covered by executable specs.
- Cross-CAR smoke demonstrates practical reuse through assembly and the same
  command, REST, Web, and timeline paths used by the application.

## Open Questions

- Should extraction rules be first-class packaged resources, component-instance
  rules, request values, or all three with explicit precedence?
- How should generic `Record` schemas be declared and validated without making
  the scraper depend on consumer domain models?
- Which normalization transforms belong in the initial stable vocabulary, and
  which should remain experimental?
- Should rule inheritance/composition be supported initially, or should named
  rules be fully expanded and versioned?
- How should multiple configured Textus Scraper instances select rule sets once
  CNCF named component-instance resolution is available?
