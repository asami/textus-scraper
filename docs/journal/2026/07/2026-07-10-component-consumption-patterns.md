# Component Consumption Patterns for Textus Scraper

## Context

Textus Scraper is intended to be a reusable CNCF/Textus component for static and dynamic scraping. ArtScene is the first consumer, but the current source-level direct import is not the desired standard route. The standard design should treat `textus-scraper` as a component with explicit runtime contracts, configuration, and rules.

This journal records the design discussion for how one component should consume another component, using `textus-scraper` as the concrete case.

## Consumption Pattern 1: One Connected Component

Pattern 1 connects one component instance of type `A` and uses it as the implementation behind a port or SPI-like contract.

Current CNCF SPI-style wiring mostly fits this pattern:

- The consuming component declares that it needs a capability.
- The subsystem or assembly provides one provider component.
- Runtime resolution installs that provider into the consumer.
- The consumer does not choose among multiple providers at each call site.

For `textus-scraper`, this means ArtScene could have one scraper capability connected:

```text
ArtScene
  -> Scraper port / SPI
  -> textus-scraper instance
```

This is suitable when the application has one scraping policy for the whole subsystem, or when the scraper component itself internally chooses static vs dynamic behavior based on request parameters and its own configuration.

## Consumption Pattern 2: Multiple Components Chosen by Purpose

Pattern 2 allows multiple component instances of the same type `A`, with the consuming service choosing one by purpose, facility, profile, tenant, or rule.

This is currently possible if the service implementation writes the lookup logic itself:

- inspect runtime / subsystem component registry;
- find named component instances;
- select one based on domain rules;
- call the selected component operation or capability.

For `textus-scraper`, ArtScene may want multiple scraper instances, for example:

```text
ArtScene
  -> textus-scraper.static-default
  -> textus-scraper.dynamic-playwright
  -> textus-scraper.strict-official-sites
  -> textus-scraper.lenient-ai-context
```

The selected instance may depend on facility metadata or fetch method:

- static official driver extraction;
- AI local-navigation source-context extraction;
- dynamic Playwright rendering for JavaScript-heavy sites;
- stricter or looser site-navigation rules.

## Why Direct Library Import Is Not the Standard Route

Directly importing implementation classes from another component, such as `org.simplemodeling.textus.scraper.impl.StaticSiteNavigator`, is convenient during early development but should not be treated as the standard component consumption model.

Problems:

- it bypasses component configuration and rules;
- it bypasses CNCF component lifecycle and assembly contracts;
- it creates packaging ambiguity for CAR archives;
- it makes the consumer depend on provider internals;
- it prevents multiple configured component instances from being selected at runtime.

The standard route should be component operation, port, or SPI consumption.

## Textus Scraper Usage Direction

Textus Scraper should expose component-level capabilities rather than requiring consumers to import implementation classes.

Expected public capabilities:

- `FetchPage`: fetch one source page through CNCF HTTP DSL.
- `NavigateSite`: bounded same-origin navigation for source context.
- `ExtractEvents`: parse source pages into generic scraped event candidates.
- `RenderPage`: future dynamic page rendering backed by Playwright.
- `DynamicScrape`: future higher-level dynamic scraping workflow.

ArtScene should call these capabilities and then perform ArtScene-specific mapping:

```text
ScrapedPage / ScrapedEvent
  -> ArtScene FetchedExhibition
  -> ArtScene update accounting and status preservation
```

Textus Scraper should not know ArtScene concepts such as `Facility`, `ExhibitionStatus`, or `FetchedExhibition`.

## Configuration and Rules

A major requirement is that component consumers should be able to create or select component instances with configuration and rules.

For `textus-scraper`, configuration/rules may include:

- static or dynamic scraping mode;
- HTTP timeout;
- user-agent and accept-language policy;
- allowed hosts and same-origin policy;
- maximum page count and link depth;
- keyword ranking rules;
- asset rejection rules;
- Playwright browser profile and resource policy;
- extraction selectors or parser profiles;
- error handling policy for HTTP status, parse failure, and blocked sites.

The desirable model is:

```text
component instance = component type + component id + config + rules
```

For example:

```text
textus-scraper.static-default
  config: static JSoup extraction
  rules: max 8 pages, same-origin only, exhibition/event/schedule keywords

textus-scraper.dynamic-default
  config: Playwright rendering
  rules: max 3 rendered pages, no external assets except required scripts
```

## CNCF Support Needed for Pattern 2

Pattern 2 should not require every service implementation to hand-roll component lookup and selection. CNCF could provide a first-class support layer for named or qualified component instances.

Possible CNCF support:

- declare component dependencies in assembly/subsystem descriptors;
- name multiple instances of the same component type;
- attach config/rules per instance;
- expose a runtime helper to resolve a component by type, name, qualifier, purpose, or tag;
- expose a typed client/operation invoker for another component;
- support selection policy such as `first available`, `by purpose`, `by tenant`, or `by rule`;
- make calltree show selected component id, rule/profile, and operation.

Potential shape:

```text
resolveComponent(component = "textus-scraper", purpose = "ai-local-navigation")
resolveComponent(component = "textus-scraper", name = "dynamic-playwright")
resolveCapability[ScraperPort](purpose = "official-driver")
```

Open design question: whether this should be modeled as named components, named ports, a component registry query, or a higher-level dependency injection mechanism.

## CNCF Support Needed for Configured Component Instances

The component creation path should support per-instance configuration and rule documents. This is especially important for reusable infrastructure components such as scraper, AI runner, search, vector store, and notification components.

Desired descriptor idea:

```yaml
components:
  - name: art-scene
    version: 0.1.0-SNAPSHOT
  - name: textus-scraper
    instance: static-default
    version: 0.1.0-SNAPSHOT
    config:
      mode: static
      timeout_seconds: 10
    rules:
      navigation:
        max_pages: 8
        same_origin: true
  - name: textus-scraper
    instance: dynamic-playwright
    version: 0.1.0-SNAPSHOT
    config:
      mode: dynamic
      engine: playwright
```

This descriptor should produce separate component instances with separate runtime configuration.

## ArtScene Implications

ArtScene should not choose scraping behavior by importing scraper internals. Instead, facility configuration can select source methods and optionally select a scraper purpose or instance.

Possible ArtScene facility fields in a later slice:

- `fetch_methods`: already models source order such as `official_driver`, `ai_web_tools`, `ai_local_navigation`, `museum_or_jp`.
- `fetch_driver`: concrete official driver key.
- future `scraper_purpose` or `scraper_profile`: optional selector for a textus-scraper component instance/profile.

For most facilities, ArtScene should use defaults:

```text
official_driver > ai_web_tools > museum_or_jp
```

For facilities that need local navigation or dynamic rendering, ArtScene can route to a configured scraper component purpose:

```text
ai_local_navigation -> textus-scraper purpose ai-source-context
official_dynamic_driver -> textus-scraper purpose official-dynamic
```

## Open Questions

- Should Pattern 2 selection be a core CNCF runtime helper, a service helper library, or a generated component client?
- Should component instance config/rules live in `assembly-descriptor.yaml`, `test.yaml`, project config, or a separate rule document?
- Should scraper profiles be persisted as component config, passed per request, or both?
- How should calltree represent cross-component calls and selected component instance/rule?
- Should Playwright dynamic scraping run in the same JVM component, as a sidecar process, or through a dedicated runtime adapter?
- How should security policy restrict scraper instances from fetching arbitrary external URLs?

## Proposed Next Steps

1. Replace direct ArtScene import of `textus-scraper.impl` with a component-level contract.
2. Implement `textus-scraper` operations for `FetchPage` and `NavigateSite` as the first component-call surface.
3. Add a CNCF sample or ArtScene smoke that assembles ArtScene with one `textus-scraper` instance and calls it through the normal runtime path.
4. Design Pattern 2 runtime support for multiple named/qualified component instances.
5. Add descriptor-level config/rule support for multiple scraper instances.
6. Keep Playwright dynamic scraping as a later extension once static component consumption is stable.
