/*
 * @since   Jul. 10, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import cats.syntax.all.*
import org.simplemodeling.textus.scraper.ScraperComponent
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCallFeaturePart
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId}
import org.goldenport.cncf.spi.toolchain.runner.ToolchainRunnerSocket
import org.goldenport.cncf.unitofwork.ExecUowM
import org.goldenport.protocol.operation.OperationResponse
import org.simplemodeling.textus.scraper.datatype.*
import org.simplemodeling.textus.scraper.value.{BrowserIdentityProfile, BrowserWaitMode, ExtractEventsResult, ExtractRecordsResult, FetchPageResult, NavigateSiteResult, RenderPageResult, ScrapedLink as ScrapedLinkValue, SelectDomElementsResult, SourceContextPage as SourceContextPageValue, SourceNavigationFailure as SourceNavigationFailureValue}

final class ComponentFactory extends Component.BundleFactory {
  def primaryFactory: Component.PrimaryComponentFactory =
    ScraperPrimaryFactory

  override def componentletFactories: Vector[Component.ComponentletFactory] =
    Vector.empty
}

abstract class ScraperParticipantFactoryBase extends ScraperComponent.Factory {
  protected final val shared_services =
    Vector(
      ScraperComponent.ScrapingService,
      ScraperComponent.AggregateService,
      ScraperComponent.ViewService,
      ScraperComponent.EntityService
    )

  protected final def component_core(
    name: String,
    componentid: ComponentId
  ): Component.Core =
    spec_create(name, componentid, shared_services)

  override val Scraping: ScraperComponent.ScrapingServiceFactory = DefaultScrapingServiceFactory()
  override val aggregate: ScraperComponent.AggregateServiceFactory = AggregateServiceFactoryImpl()
  override val view: ScraperComponent.ViewServiceFactory = ViewServiceFactoryImpl()
  override val entity: ScraperComponent.EntityServiceFactory = DefaultEntityServiceFactory()
}

final class ScraperPrimaryComponent extends ScraperComponent with ToolchainRunnerSocket {
  override def spiRequired: Boolean = false
}

object ScraperPrimaryFactory extends ScraperParticipantFactoryBase with Component.PrimaryComponentFactory {
  override protected def create_Component(params: ComponentCreate): Component =
    new ScraperPrimaryComponent()

  override protected def create_Core(
    params: ComponentCreate,
    comp: Component
  ): Component.Core =
    component_core(ScraperComponent.name, ScraperComponent.componentId)
}

final class DefaultScrapingServiceFactory extends ScraperComponent.ScrapingServiceFactory {
  import ScraperComponent.ScrapingService.*

  private val _static_source_loader = StaticSourceLoader.dsl(
    StaticSourceLoader.Options(
      fixtureConfigKey = _ => Some("textus.scraper.fetch.fixture-baseurl")
    )
  )

  override def createFetchPageActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: FetchPageRequest
  ): FetchPageActionCall =
    FetchPageActionCallImpl(core, action)

  override def createNavigateSiteActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: NavigateSiteRequest
  ): NavigateSiteActionCall =
    NavigateSiteActionCallImpl(core, action)

  override def createRenderPageActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: RenderPageRequest
  ): RenderPageActionCall =
    RenderPageActionCallImpl(core, action)

  override def createSelectDomElementsActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: SelectDomElementsRequest
  ): SelectDomElementsActionCall =
    SelectDomElementsActionCallImpl(core, action)

  override def createExtractRecordsActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: ExtractRecordsRequest
  ): ExtractRecordsActionCall =
    ExtractRecordsActionCallImpl(core, action)

  override def createExtractEventsActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: ExtractEventsRequest
  ): ExtractEventsActionCall =
    ExtractEventsActionCallImpl(core, action)

  private final case class FetchPageActionCallImpl(
    core: org.goldenport.cncf.action.ActionCall.Core,
    override val action: FetchPageRequest
  ) extends FetchPageActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      exec_from(_fetch_page(core, action.record)).map(x => OperationResponse(x.toRecord()))
  }

  private final case class NavigateSiteActionCallImpl(
    core: org.goldenport.cncf.action.ActionCall.Core,
    override val action: NavigateSiteRequest
  ) extends NavigateSiteActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      exec_from(_navigate_site(core, action.record)).map(x => OperationResponse(x.toRecord()))
  }

  private final case class RenderPageActionCallImpl(
    core: org.goldenport.cncf.action.ActionCall.Core,
    override val action: RenderPageRequest
  ) extends RenderPageActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      exec_from(_render_page(core, action.record)).map(x => OperationResponse(x.toRecord()))
  }

  private final case class SelectDomElementsActionCallImpl(
    core: org.goldenport.cncf.action.ActionCall.Core,
    override val action: SelectDomElementsRequest
  ) extends SelectDomElementsActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      exec_from(_select_dom_elements(action.record)).map(x => OperationResponse(x.toRecord()))
  }

  private final case class ExtractRecordsActionCallImpl(
    core: org.goldenport.cncf.action.ActionCall.Core,
    override val action: ExtractRecordsRequest
  ) extends ExtractRecordsActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      exec_from(_extract_records(core, action.record)).map(x => OperationResponse(x.toRecord()))
  }

  private final case class ExtractEventsActionCallImpl(
    core: org.goldenport.cncf.action.ActionCall.Core,
    override val action: ExtractEventsRequest
  ) extends ExtractEventsActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      exec_from(_extract_events(core, action.record)).map(x => OperationResponse(x.toRecord()))
  }

  private def _fetch_page(
    core: org.goldenport.cncf.action.ActionCall.Core,
    request: org.goldenport.record.Record
  ): Consequence[FetchPageResult] =
    request.getString("url") match {
      case Some(url) =>
        _static_source_loader.load(core, url) match {
          case StaticSourceLoader.Loaded(_, status, body) =>
            HtmlPageExtractor.extract(url, status, body)
              .map { page =>
                FetchPageResult(
                  url = Some(ScrapeUrl(page.url)),
                  status = Some(page.status),
                  title = page.title.map(ScrapedTitle.apply),
                  text = Some(ScrapedText(page.text)),
                  body = Some(ScrapedHtml(page.body)),
                  links = page.links.map(x => ScrapedLinkValue(
                    ScrapeUrl(x.url),
                    x.label.map(ScrapedText.apply),
                    x.score
                  ))
                )
              }
              .map(Consequence.success)
              .getOrElse(Consequence.resourceInvalid(s"Fetched page has no visible HTML content: $url"))
          case StaticSourceLoader.Failed(_, message) =>
            Consequence.serviceUnavailable(message)
        }
      case None =>
        Consequence.resourceInvalid("FetchPageRequest.url is required")
    }

  private def _navigate_site(
    core: org.goldenport.cncf.action.ActionCall.Core,
    request: org.goldenport.record.Record
  ): Consequence[NavigateSiteResult] =
    request.getString("url") match {
      case Some(url) =>
        val options = SourceNavigationOptions(
          maxPages = request.getInt("max_pages").getOrElse(SourceNavigationOptions().maxPages),
          maxTextChars = request.getInt("max_text_chars").getOrElse(SourceNavigationOptions().maxTextChars)
        )
        val result = StaticSiteNavigator.loadContext(core, Vector(url), _static_source_loader, options)
        Consequence.success(NavigateSiteResult(
          pages = result.pages.map(x => SourceContextPageValue(
            ScrapeUrl(x.url),
            x.title.map(ScrapedTitle.apply),
            ScrapedText(x.text)
          )),
          failures = result.failures.map(x => SourceNavigationFailureValue(
            ScrapeErrorKind(x.kind.name),
            ScrapeErrorMessage(x.message)
          ))
        ))
      case None =>
        Consequence.resourceInvalid("NavigateSiteRequest.url is required")
    }

  private def _select_dom_elements(
    request: org.goldenport.record.Record
  ): Consequence[SelectDomElementsResult] =
    org.simplemodeling.textus.scraper.value.SelectDomElementsRequest.createC(request)
      .flatMap(DomExtraction.selectDomElements)

  private def _extract_records(
    core: org.goldenport.cncf.action.ActionCall.Core,
    request: org.goldenport.record.Record
  ): Consequence[ExtractRecordsResult] = {
    given org.goldenport.cncf.context.ExecutionContext = core.executionContext
    org.simplemodeling.textus.scraper.value.ExtractRecordsRequest.createC(request)
      .recoverWith { conclusion =>
        Consequence.argumentInvalid(
          s"ExtractRecords request decode failed: ${conclusion.display}"
        )
      }
      .flatMap(
        DomExtraction.extractRecords(
          _,
          Some(url => _static_source_loader.load(core, url)),
          (name, version) =>
            NamedExtractionRules.resolve(
              name,
              version,
              ExtractionRuleConfig(core).catalog
            )
        )
      )
  }

  private def _extract_events(
    core: org.goldenport.cncf.action.ActionCall.Core,
    request: org.goldenport.record.Record
  ): Consequence[ExtractEventsResult] = {
    given org.goldenport.cncf.context.ExecutionContext = core.executionContext
    org.simplemodeling.textus.scraper.value.ExtractEventsRequest.createC(request)
      .flatMap { eventrequest =>
        _event_source(core, eventrequest).flatMap { case (body, baseurl) =>
          val extractionrequest = org.simplemodeling.textus.scraper.value.ExtractRecordsRequest(
            body = ScrapedHtml(body),
            base_url = baseurl.map(ScrapeUrl.apply),
            inline_rule = Some(EventExtraction.compatibilityRule(eventrequest.selectors.map(_.value))),
            rule_name = None,
            rule_version = None,
            context = None,
            offset = eventrequest.offset,
            limit = eventrequest.limit
          )
          DomExtraction.extractRecords(
            extractionrequest,
            Some(url => _static_source_loader.load(core, url))
          ).map { extracted =>
            val events = EventExtraction.events(extracted.records)
            ExtractEventsResult(events, extracted.diagnostics)
          }
        }
      }
  }

  private def _event_source(
    core: org.goldenport.cncf.action.ActionCall.Core,
    request: org.simplemodeling.textus.scraper.value.ExtractEventsRequest
  ): Consequence[(String, Option[String])] =
    request.body match {
      case Some(body) => Consequence.success(body.value -> request.url.map(_.value))
      case None =>
        request.url match {
          case Some(url) =>
            _static_source_loader.load(core, url.value) match {
              case StaticSourceLoader.Loaded(_, status, body)
                  if status >= 200 && status < 300 =>
                Consequence.success(body -> Some(url.value))
              case StaticSourceLoader.Loaded(_, status, _) =>
                Consequence.serviceUnavailable(
                  s"ExtractEvents source returned HTTP $status"
                )
              case StaticSourceLoader.Failed(_, message) =>
                Consequence.serviceUnavailable(message)
            }
          case None =>
            Consequence.resourceInvalid(
              "ExtractEvents requires body or url"
            )
        }
    }


  private def _render_page(
    core: org.goldenport.cncf.action.ActionCall.Core,
    request: org.goldenport.record.Record
  ): Consequence[RenderPageResult] =
    core.component.collect {
      case socket: ToolchainRunnerSocket if socket.isSpiInstalled => socket.toolchainRunner
    } match {
      case Some(runner) =>
        given org.goldenport.cncf.context.ExecutionContext = core.executionContext
        _record_text(request, "url") match {
          case Some(url) =>
            DynamicPageRenderingLogic.render(
              runner,
              DynamicPageRenderRequest(
                url,
                _record_text(request, "wait_until"),
                _record_text(request, "wait_for_selector"),
                _record_text(request, "user_agent"),
                _record_text(request, "browser_profile"),
                request.getInt("timeout_seconds"),
                request.getInt("max_text_chars")
              )
            ).map { rendered =>
              RenderPageResult(
                url = Some(ScrapeUrl(rendered.requestedUrl)),
                final_url = Some(ScrapeUrl(rendered.page.url)),
                status = Some(rendered.page.status),
                title = rendered.page.title.map(ScrapedTitle.apply),
                text = Some(ScrapedText(rendered.page.text)),
                body = Some(ScrapedHtml(rendered.page.body)),
                links = rendered.page.links.map(x => ScrapedLinkValue(
                  ScrapeUrl(x.url),
                  x.label.map(ScrapedText.apply),
                  x.score
                )),
                engine = Some(BrowserEngine(rendered.engine)),
                browser = Some(BrowserName(rendered.browser)),
                rendered_at = Some(ScrapedTimestamp(rendered.renderedAt))
              )
            }
          case None => Consequence.resourceInvalid("RenderPageRequest.url is required")
        }
      case None =>
        Consequence.serviceUnavailable("ToolchainRunner SPI is required for RenderPage")
    }

  private def _record_text(
    record: org.goldenport.record.Record,
    key: String
  ): Option[String] =
    record.getAny(key).flatMap {
      case null => None
      case value: BrowserWaitMode => Some(value.value)
      case value: BrowserIdentityProfile => Some(value.value)
      case value: org.goldenport.record.Record =>
        value.getString("value").orElse(value.getAny("value").map(_.toString))
      case value: String =>
        Some(value)
      case value => Some(value.toString)
    }.map(_normalized_text).filter(_.nonEmpty)

  private def _normalized_text(value: String): String = {
    val text = value.stripPrefix("Record").trim
    if (text.startsWith("value="))
      text.stripPrefix("value=").trim
    else if (text.startsWith("(value=") && text.endsWith(")"))
      text.stripPrefix("(value=").stripSuffix(")").trim
    else
      text
  }

  private final case class ExtractionRuleConfig(
      core: org.goldenport.cncf.action.ActionCall.Core
  ) extends org.goldenport.cncf.action.ActionCall.Core.Holder
      with ActionCallFeaturePart {
    def catalog: Option[String] =
      config_string(NamedExtractionRules.configurationKey)
  }
  }

object DefaultScrapingServiceFactory {
  def apply(): DefaultScrapingServiceFactory = new DefaultScrapingServiceFactory()
  }

final class DefaultEntityServiceFactory extends ScraperComponent.EntityServiceFactory

object DefaultEntityServiceFactory {
  def apply(): DefaultEntityServiceFactory = new DefaultEntityServiceFactory()
  }

final class AggregateServiceFactoryImpl extends ScraperComponent.AggregateServiceFactory

object AggregateServiceFactoryImpl {
  def apply(): AggregateServiceFactoryImpl = new AggregateServiceFactoryImpl()
}

final class ViewServiceFactoryImpl extends ScraperComponent.ViewServiceFactory

object ViewServiceFactoryImpl {
  def apply(): ViewServiceFactoryImpl = new ViewServiceFactoryImpl()
}
