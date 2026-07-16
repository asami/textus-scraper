/*
 * @since   Jul. 13, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.impl.{DomExtraction, NamedExtractionRules}
import org.simplemodeling.textus.scraper.value.ExtractRecordsRequest

final class NamedExtractionRulesSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  private given ExecutionContext = ExecutionContext.create()

  "Textus Scraper named extraction rules" should {
    "resolve and execute the packaged default rule" in {
      Given("the packaged generic-event rule and representative event HTML")
      val request = ExtractRecordsRequest(
        body =
          """
            |<article class="event">
            |  <h2>Summer exhibition</h2>
            |  <p class="period">July 1, 2026 - September 30, 2026</p>
            |  <a href="/events/summer">Details</a>
            |</article>
            |""".stripMargin,
        base_url = Some("https://museum.example/"),
        inline_rule = None,
        rule_name = Some("generic-event"),
        rule_version = None,
        context = None,
        offset = None,
        limit = None
      )

      When("ExtractRecords resolves the rule through the named-rule catalog")
      val result = _success(
        DomExtraction.extractRecords(
          request,
          namedruleresolver = (name, version) =>
            NamedExtractionRules.resolve(name, version, None)
        )
      )

      Then("the default version and normalized event fields are returned")
      result.effective_rule_name.map(_.value) shouldBe Some("generic-event")
      result.effective_rule_version.map(_.value) shouldBe Some("1")
      result.records should have size 1
      result.records.head.getString("title") shouldBe Some("Summer exhibition")
      result.records.head.getString("period_start") shouldBe Some("2026-07-01")
      result.records.head.getString("period_end") shouldBe Some("2026-09-30")
    }

    "prefer a configured rule over the packaged rule" in {
      Given("a configured catalog replacing generic-event version 1")
      val configured =
        """
          |{
          |  "rules": [{
          |    "name": "generic-event",
          |    "version": "1",
          |    "default": true,
          |    "record_selectors": ["section.configured"],
          |    "selector_policy": "first_non_empty",
          |    "fields": [{
          |      "name": "title",
          |      "required": true,
          |      "candidates": [{"source": "text", "selector": "h4"}],
          |      "normalizers": []
          |    }],
          |    "filters": [],
          |    "deduplicate_fields": []
          |  }]
          |}
          |""".stripMargin

      When("the same named version is resolved")
      val rule = _success(
        NamedExtractionRules.resolve(
          "generic-event",
          Some("1"),
          Some(configured)
        )
      )

      Then("the configured component-instance rule wins")
      rule.record_selectors.map(_.value) shouldBe Vector("section.configured")
      rule.fields.head.candidates.head.selector.map(_.value) shouldBe Some("h4")
    }

    "reject malformed, ambiguous, and unknown catalogs structurally" in {
      Given("invalid JSON, duplicate versions, and an unknown rule request")
      val duplicate =
        """
          |{"rules":[
          | {"name":"duplicate","version":"1","default":true,"record_selectors":["a"],"selector_policy":"union","fields":[],"filters":[],"deduplicate_fields":[]},
          | {"name":"duplicate","version":"1","record_selectors":["b"],"selector_policy":"union","fields":[],"filters":[],"deduplicate_fields":[]}
          |]}
          |""".stripMargin

      When("each catalog or request is resolved")
      val results = Vector(
        NamedExtractionRules.resolve("generic-event", None, Some("not-json")),
        NamedExtractionRules.resolve("duplicate", None, Some(duplicate)),
        NamedExtractionRules.resolve("unknown-rule", None, None)
      )

      Then("none falls through silently to an unrelated rule")
      all(results) shouldBe a[Consequence.Failure[_]]
    }
  }

  private def _success[A](result: Consequence[A]): A =
    result.toOption.getOrElse(fail(result.toString))
}
