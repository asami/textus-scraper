/*
 * @since   Jul. 13, 2026
 * @version Aug.  6, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.goldenport.Consequence
import org.goldenport.cncf.action.Action
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.operation.OperationConfidentiality
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.impl
import org.simplemodeling.textus.scraper.value.*

final class DomExtractionOperationSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  "Textus Scraper extraction operations" should {
    "carry repeated projection records through the CNCF action path" in {
      Given("a Scraper component and a SelectDomElements request with one projection Record")
      val component = _component_under_test()
      val projection = DomProjection(
        "title",
        DomProjectionSource.nested_text,
        Some("h2"),
        None,
        None,
        None,
        None
      )
      given ExecutionContext = component.logic.executionContext()

      When("the generated operation request executes through the component action engine")
      val result = _execute(
        component,
        "SelectDomElements",
        Property("body", "<article><h2>Operation Exhibition</h2></article>", None),
        Property("selector", "article", None),
        Property("projections", Vector(projection.toRecord()), None)
      )

      Then("the generated repeated Record reader and handwritten service return the projected row")
      val response = _response_record(result)
      val elements = _record_vector(response, "elements")
      elements should have size 1
      elements.head.getString("title") shouldBe Some("Operation Exhibition")
    }

    "carry an inline extraction rule through the CNCF action path" in {
      Given("a Scraper component and an inline ExtractRecords rule")
      val component = _component_under_test()
      val rule = ExtractionRule(
        Some("operation-rule"),
        Some("1"),
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "title",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.text,
                Some("h2"),
                None,
                None,
                None,
                Vector.empty
              )
            ),
            Vector(
              NormalizationRule(
                "remove_stop_words",
                Vector(RuleParameter("value", "開催中の展覧会"))
              )
            )
          )
        ),
        Vector(
          RecordFilterRule(
            "exclude_exact",
            Some("title"),
            Some("Ignore"),
            Vector.empty
          )
        ),
        Vector.empty,
        None
      )
      given ExecutionContext = component.logic.executionContext()

      When("the generated operation request executes through the component action engine")
      val result = _execute(
        component,
        "ExtractRecords",
        Property(
          "body",
          "<article><h2>開催中の展覧会 Cafe\u0301   Exhibition</h2></article><article><h2>Ignore</h2></article>",
          None
        ),
        Property("inline_rule", rule.toRecord(), None)
      )

      Then("the nested generated rule and Record result survive the public boundary")
      val response = _response_record(result)
      val records = _record_vector(response, "records")
      records should have size 1
      records.head.getString("title") shouldBe Some("Café Exhibition")
      response.getString("effective_rule_name") shouldBe Some("operation-rule")
    }

    "expose ExtractEvents as a typed facade over the compatibility record rule" in {
      Given("one event card and the framework-owned compatibility extraction rule")
      val component = _component_under_test()
      val body =
        """<article class="event">
          |  <h2>光と色の展覧会</h2>
          |  <p class="period">2026年7月1日 - 9月30日</p>
          |  <p class="description">色彩表現を紹介します。</p>
          |  <a href="/events/light">詳細</a>
          |</article>""".stripMargin
      val baseurl = "https://museum.example/program/"
      val rule = impl.EventExtraction.compatibilityRule(Vector("article.event"))
      given ExecutionContext = component.logic.executionContext()

      When("the generic rule and public ExtractEvents operation evaluate the same card")
      val extracted = impl.DomExtraction.extractRecords(
        org.simplemodeling.textus.scraper.value.ExtractRecordsRequest(
          body,
          Some(baseurl),
          Some(rule),
          None,
          None,
          None,
          None,
          None
        )
      ).toOption.getOrElse(fail("ExtractRecords compatibility result missing"))
      val operationresult = _execute(
        component,
        "ExtractEvents",
        Property("url", baseurl, None),
        Property("body", body, None),
        Property("selectors", Vector("article.event"), None)
      )

      Then("the facade returns the same accepted event values and diagnostics")
      val expected = impl.EventExtraction.events(extracted.records).map { event =>
        (
          event.title.value,
          event.period_start.value,
          event.period_end.value,
          event.source_url.map(_.value),
          event.description.map(_.value)
        )
      }
      val response = _response_record(operationresult)
      val actual = _record_vector(response, "events").map { event =>
        (
          event.getString("title").get,
          event.getString("period_start").get,
          event.getString("period_end").get,
          event.getString("source_url"),
          event.getString("description")
        )
      }
      actual shouldBe expected
      _record_vector(response, "diagnostics").map(_.getString("kind")) shouldBe
        extracted.diagnostics.map(x => Some(x.kind.value))
    }

    "resolve named extraction rules from component configuration" in {
      Given("a component instance with a configured extraction rule catalog")
      val catalog =
        """
          |{"rules":[{
          |  "name":"configured-card",
          |  "version":"2026-07",
          |  "default":true,
          |  "record_selectors":["section.card"],
          |  "selector_policy":"first_non_empty",
          |  "fields":[{
          |    "name":"title",
          |    "required":true,
          |    "candidates":[{"source":"text","selector":"h3"}],
          |    "normalizers":[]
          |  }],
          |  "filters":[],
          |  "deduplicate_fields":[]
          |}]}
          |""".stripMargin
      val component = _component_under_test(
        Map(impl.NamedExtractionRules.configurationKey -> catalog)
      )
      given ExecutionContext = component.logic.executionContext()

      When("the public operation selects the configured rule by name")
      val result = _execute(
        component,
        "ExtractRecords",
        Property("body", "<section class=\"card\"><h3>Configured exhibition</h3></section>", None),
        Property("rule_name", "configured-card", None)
      )

      Then("the component config reaches the named-rule resolver")
      val response = _response_record(result)
      _record_vector(response, "records").head.getString("title") shouldBe Some(
        "Configured exhibition"
      )
      response.getString("effective_rule_name") shouldBe Some("configured-card")
      response.getString("effective_rule_version") shouldBe Some("2026-07")
    }

    "classify source HTML, context, and generic Record output as sensitive" in {
      Given("the generated extraction operation metadata")
      val component = _component_under_test()

      When("request and response confidentiality are inspected")
      val selectrequest = OperationConfidentiality.request(component, "SelectDomElements")
      val selectresponse = OperationConfidentiality.response(component, "SelectDomElements")
      val extractrequest = OperationConfidentiality.request(component, "ExtractRecords")
      val extractresponse = OperationConfidentiality.response(component, "ExtractRecords")

      Then("HTML-bearing inputs and generic Record outputs are protected from ordinary tracing")
      selectrequest.get("body").map(_.label) shouldBe Some("sensitive")
      selectresponse.get("elements").map(_.label) shouldBe Some("sensitive")
      extractrequest.get("body").map(_.label) shouldBe Some("sensitive")
      extractrequest.get("context").map(_.label) shouldBe Some("sensitive")
      extractresponse.get("records").map(_.label) shouldBe Some("sensitive")
      extractresponse.get("field_provenance").map(_.label) shouldBe Some(
        "sensitive"
      )
      extractresponse
        .get("rejected_field_provenance")
        .map(_.label) shouldBe Some("sensitive")
    }
  }

  private def _component_under_test(
      configuration: Map[String, String] = Map.empty
  ): impl.ScraperPrimaryComponent = {
    val bundlefactory = new impl.ComponentFactory()
    val subsystem = RuntimeBindingAdmissionFixture.admit(
      new Subsystem(
        name = "textus-scraper-dom-operation-spec",
        configuration = ResolvedConfiguration(
          Configuration(
            configuration.view
              .mapValues(ConfigurationValue.StringValue.apply)
              .toMap
          ),
          ConfigurationTrace.empty
        )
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
      case other => Consequence.operationInvalid(s"Extraction action expected but got $other")
    }
  }

  private def _response_record(result: Consequence[OperationResponse]): Record =
    result.toOption.collect {
      case OperationResponse.RecordResponse(record) => record
    }.getOrElse(fail(result.toString))

  private def _record_vector(
      record: Record,
      key: String
  ): Vector[Record] =
    record.getAny(key).toVector.flatMap {
      case values: Seq[?] => values.collect { case value: Record => value }.toVector
      case value: Record  => Vector(value)
      case _              => Vector.empty
    }
}
