/*
 * @since   Jul. 12, 2026
 * @version Aug.  6, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.goldenport.Consequence
import org.goldenport.cncf.action.Action
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.operation.OperationConfidentiality
import org.goldenport.cncf.spi.toolchain.runner.*
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.impl
import org.simplemodeling.textus.scraper.value.*

final class DynamicPageRenderingLogicSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "Textus Scraper static and dynamic runtime boundary" should {
    "delegate browser controls and normalize rendered HTML through the component operation" in {
      Given("a Scraper component with a deterministic ToolchainRunner provider")
      val component = _component_under_test()
      val runner = RecordingToolchainRunner(Consequence.success(_rendered_response()))
      component.withToolchainRunner(runner)
      given ExecutionContext = component.logic.executionContext()

      When("RenderPage is executed with explicit browser controls")
      val result = _execute(
        component,
        "RenderPage",
        Property("url", "https://museum.example/exhibitions", None),
        Property("wait_until", "networkidle", None),
        Property("wait_for_selector", "#current", None),
        Property("user_agent", "Mozilla/5.0 Chrome/138.0.0.0", None),
        Property("browser_profile", "reviewed_site_compatibility", None),
        Property("timeout_seconds", "45", None),
        Property("max_text_chars", "32", None)
      )

      Then("the browser request reaches ToolchainRunner structurally")
      runner.receivedRequest.map(_.waitUntil) shouldBe Some(Some("networkidle"))
      runner.receivedRequest.map(_.waitForSelector) shouldBe Some(Some("#current"))
      runner.receivedRequest.map(_.timeoutSeconds) shouldBe Some(Some(45))
      runner.receivedRequest.map(_.userAgent) shouldBe Some(Some("Mozilla/5.0 Chrome/138.0.0.0"))
      runner.receivedRequest.map(_.browserProfile) shouldBe Some(Some("reviewed_site_compatibility"))

      And("the rendered HTML is normalized into the public scraper result")
      val record = result.toOption.collect {
        case OperationResponse.RecordResponse(value) => value
      }.getOrElse(fail("RenderPage record response missing"))
      record.getString("final_url") shouldBe Some("https://museum.example/current")
      record.getString("title") shouldBe Some("Dynamic Museum")
      record.getString("text").get.length should be <= 32
      record.getString("body").get should include("Current exhibition")
      record.getString("engine") shouldBe Some("playwright")
      record.getString("browser") shouldBe Some("chromium")
    }

    "publish rendered HTML as sensitive operation output" in {
      Given("the generated Scraper operation metadata")
      val component = _component_under_test()

      When("RenderPage response confidentiality is inspected")
      val confidentiality = OperationConfidentiality.response(component, "RenderPage")

      Then("the rendered body is classified as sensitive")
      confidentiality.get("body").map(_.label) shouldBe Some("sensitive")
    }

    "keep static extraction available when the optional ToolchainRunner SPI is absent" in {
      Given("a static-only Scraper component without a ToolchainRunner provider")
      val component = _component_under_test()
      given ExecutionContext = component.logic.executionContext()
      val rule = ExtractionRule(
        Some("static-without-browser"),
        Some("1"),
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "title",
            Some(true),
            Vector(
              FieldSourceRule(FieldSourceKind.text, Some("h2"), None, None, None, Vector.empty)
            ),
            Vector.empty
          )
        ),
        Vector.empty,
        Vector.empty,
        None
      )

      When("static extraction and dynamic rendering are requested through the same component")
      val staticresult = _execute(
        component,
        "ExtractRecords",
        Property("body", "<article><h2>Static Exhibition</h2></article>", None),
        Property("inline_rule", rule.toRecord(), None)
      )
      val dynamicresult = _execute(
        component,
        "RenderPage",
        Property("url", "https://museum.example/", None)
      )

      Then("static DOM extraction succeeds without installing a browser provider")
      val staticrecord = staticresult.toOption.collect {
        case OperationResponse.RecordResponse(value) => value
      }.getOrElse(fail("ExtractRecords record response missing"))
      val records = _record_vector(staticrecord, "records")
      records should have size 1
      records.head.getString("title") shouldBe Some("Static Exhibition")

      And("only the dynamic operation fails with a structured unavailable result")
      dynamicresult shouldBe a[Consequence.Failure[_]]
      dynamicresult.asInstanceOf[Consequence.Failure[_]].conclusion.status.webCode.code shouldBe 503
    }

    "preserve provider failure and reject invalid text limits" in {
      Given("a Scraper component with one failing browser provider")
      val component = _component_under_test()
      val failedrunner = RecordingToolchainRunner(
        Consequence.serviceUnavailable("planned browser failure")
      )
      component.withToolchainRunner(failedrunner)
      given ExecutionContext = component.logic.executionContext()

      When("the public RenderPage operation evaluates provider and validation failures")
      val providerfailure = _execute(
        component,
        "RenderPage",
        Property("url", "https://museum.example/", None)
      )
      val validationfailure = _execute(
        component,
        "RenderPage",
        Property("url", "https://museum.example/", None),
        Property("max_text_chars", "100001", None)
      )

      Then("both failures remain structured across the generated operation boundary")
      providerfailure shouldBe a[Consequence.Failure[_]]
      val providerconclusion =
        providerfailure.asInstanceOf[Consequence.Failure[_]].conclusion
      providerconclusion.status.webCode.code shouldBe 503
      providerconclusion.display should include("planned browser failure")
      validationfailure shouldBe a[Consequence.Failure[_]]
      validationfailure
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display shouldBe "maxTextChars must be between 1 and 100000"
      failedrunner.callCount shouldBe 1
    }

    "reject a rendered document without visible content" in {
      Given("a Scraper component with a browser provider returning an empty rendered body")
      val component = _component_under_test()
      val emptyresponse = _rendered_response().copy(html = "<html><body><script>window.app = true</script></body></html>")
      val runner = RecordingToolchainRunner(Consequence.success(emptyresponse))
      component.withToolchainRunner(runner)
      given ExecutionContext = component.logic.executionContext()

      When("RenderPage normalizes the rendered document through the public operation")
      val result = _execute(
        component,
        "RenderPage",
        Property("url", "https://museum.example/", None)
      )

      Then("the empty dynamic page remains a structured invalid-source failure")
      result shouldBe a[Consequence.Failure[_]]
      runner.callCount shouldBe 1
    }
  }

  private def _component_under_test(): impl.ScraperPrimaryComponent = {
    val bundlefactory = new impl.ComponentFactory()
    val subsystem = RuntimeBindingAdmissionFixture.admit(
      new Subsystem(
        name = "textus-scraper-dynamic-spec",
        configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
      )
    )
    val bundle = bundlefactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))
    subsystem.add(bundle.participants)
    bundle.primary.asInstanceOf[impl.ScraperPrimaryComponent]
  }

  private def _execute(
    component: impl.ScraperPrimaryComponent,
    operation: String,
    properties: Property*
  )(using ctx: ExecutionContext): Consequence[OperationResponse] = {
    val request = Request.of(
      component = ScraperComponent.name,
      service = "Scraping",
      operation = operation,
      properties = properties.toList
    )
    component.logic.makeOperationRequest(request).flatMap {
      case action: Action => component.logic.executeAction(action, ctx)
      case other => Consequence.operationInvalid(s"Scraping action expected but got $other")
    }
  }

  private def _record_vector(
    record: Record,
    key: String
  ): Vector[Record] =
    record.getAny(key).toVector.flatMap {
      case values: Seq[?] => values.collect { case value: Record => value }.toVector
      case value: Record  => Vector(value)
      case _              => Vector.empty
    }

  private def _rendered_response(): RenderedWebPageResponse =
    RenderedWebPageResponse(
      requestedUrl = "https://museum.example/exhibitions",
      finalUrl = "https://museum.example/current",
      status = Some(200),
      title = Some("Provider title"),
      html = "<html><head><title>Dynamic Museum</title></head><body><main id='current'>Current exhibition from JavaScript</main><a href='/schedule'>Schedule</a></body></html>",
      renderedAt = "2026-07-12T00:00:00Z",
      engine = "playwright",
      browser = "chromium"
    )

  private final case class RecordingToolchainRunner(
    response: Consequence[RenderedWebPageResponse]
  ) extends ToolchainRunner {
    private var _received: Option[RenderWebPageRequest] = None
    private var _call_count: Int = 0

    def receivedRequest: Option[RenderWebPageRequest] = _received
    def callCount: Int = _call_count

    def convertSvgToPdf(req: ConvertSvgToPdfRequest)(using ExecutionContext): Consequence[ToolchainArtifactResponse] =
      Consequence.notImplemented("unused")

    def convertSvgPagesToPdf(req: ConvertSvgPagesToPdfRequest)(using ExecutionContext): Consequence[ToolchainArtifactResponse] =
      Consequence.notImplemented("unused")

    override def renderWebPage(req: RenderWebPageRequest)(using ExecutionContext): Consequence[RenderedWebPageResponse] = {
      _received = Some(req)
      _call_count += 1
      response
    }
  }
}
