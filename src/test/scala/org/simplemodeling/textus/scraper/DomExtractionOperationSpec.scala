/*
 * @since   Jul. 13, 2026
 * @version Jul. 13, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.goldenport.Consequence
import org.goldenport.cncf.action.Action
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.operation.OperationConfidentiality
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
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
        Vector.empty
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

  private def _component_under_test(): impl.ScraperPrimaryComponent = {
    val bundlefactory = new impl.ComponentFactory()
    val subsystem = new Subsystem(
      name = "textus-scraper-dom-operation-spec",
      configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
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
