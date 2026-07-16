/*
 * @since   Jul. 13, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import java.util.Locale
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.impl.DomExtraction
import org.simplemodeling.textus.scraper.value.*

final class DomExtractionSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  private given ExecutionContext = {
    val base = ExecutionContext.create().asInstanceOf[ExecutionContext.Instance]
    base.copy(core = base.core.copy(locale = Locale.JAPAN))
  }

  "Textus Scraper DOM extraction" should {
    "collect bounded resolved URLs from one record" in {
      val html =
        """<html><body><article>
          |<a href="/event/1">Event</a>
          |<a href="https://museum.example/exhibitions">Museum</a>
          |<a href="https://museum.example/exhibitions">Duplicate</a>
          |</article></body></html>""".stripMargin
      val rule = ExtractionRule(
        Some("resolved-urls"),
        Some("1"),
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "links",
            Some(true),
            Vector(FieldSourceRule(
              FieldSourceKind.resolved_urls,
              Some("a[href]"),
              Some("href"),
              None,
              None,
              Vector(RuleParameter("max_elements", "8"))
            )),
            Vector.empty
          )
        ),
        Vector.empty,
        Vector.empty,
        None
      )

      val request = ExtractRecordsRequest(
        html,
        Some("https://www.museum.or.jp/event/"),
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )
      val result = _success(DomExtraction.extractRecords(request))

      result.records should have size 1
      result.records.head.getAny("links") shouldBe Some(Vector(
        "https://www.museum.or.jp/event/1",
        "https://museum.example/exhibitions"
      ))
    }

    "fall through when a resolved URL source targets an element without the attribute" in {
      val rule = ExtractionRule(
        Some("resolved-url-fallback"),
        Some("1"),
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(ExtractionFieldRule(
          "source_url",
          Some(true),
          Vector(
            FieldSourceRule(FieldSourceKind.resolved_url, None, Some("href"), None, None, Vector.empty),
            FieldSourceRule(FieldSourceKind.resolved_url, Some("a[href]"), Some("href"), None, None, Vector.empty)
          ),
          Vector.empty
        )),
        Vector.empty,
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        "<article><a href='/event/42'>Event</a></article>",
        Some("https://www.museum.or.jp/event/"),
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      val result = _success(DomExtraction.extractRecords(request))

      result.records.head.getString("source_url") shouldBe Some(
        "https://www.museum.or.jp/event/42"
      )
    }

    "project representative exhibition cards into CNCF records" in {
      Given(
        "museum HTML with repeated exhibition cards and relative detail links"
      )
      val request = SelectDomElementsRequest(
        body = _museum_html,
        base_url = Some("https://museum.example/exhibitions/"),
        selector = "article.exhibition",
        projections = Vector(
          DomProjection(
            "title",
            DomProjectionSource.nested_text,
            Some("h2"),
            None,
            None,
            None,
            None
          ),
          DomProjection(
            "period",
            DomProjectionSource.nested_text,
            Some(".period"),
            None,
            None,
            None,
            None
          ),
          DomProjection(
            "source_url",
            DomProjectionSource.resolved_url,
            Some("a.detail"),
            Some("href"),
            None,
            None,
            None
          )
        ),
        offset = None,
        limit = None
      )

      When("SelectDomElements executes bounded DOM projections")
      val result = _success(DomExtraction.selectDomElements(request))

      Then(
        "each selected card becomes a Record without exposing JSoup elements"
      )
      result.elements should have size 2
      result.elements.head.getString("title") shouldBe Some("光と色の展覧会")
      result.elements.head.getString("period") shouldBe Some(
        "2026年7月1日 - 9月30日"
      )
      result.elements.head.getString("source_url") shouldBe Some(
        "https://museum.example/exhibitions/light-and-color"
      )
      result.diagnostics shouldBe empty
    }

    "apply offset and limit after DOM selection" in {
      Given("a repeated exhibition list and a one-row window")
      val request = SelectDomElementsRequest(
        _museum_html,
        Some("https://museum.example/exhibitions/"),
        "article.exhibition",
        Vector(
          DomProjection(
            "title",
            DomProjectionSource.nested_text,
            Some("h2"),
            None,
            None,
            None,
            None
          )
        ),
        Some(1),
        Some(1)
      )

      When("the DOM projection is evaluated")
      val result = _success(DomExtraction.selectDomElements(request))

      Then("only the requested record window is returned")
      result.elements.map(_.getString("title")) shouldBe Vector(Some("次回企画展"))
      result.diagnostics shouldBe empty
    }

    "report a stable diagnostic when a selector matches no elements" in {
      Given("museum HTML without an element matching the requested selector")
      val request = SelectDomElementsRequest(
        _museum_html,
        Some("https://museum.example/exhibitions/"),
        "article.notice",
        Vector.empty,
        None,
        None
      )

      When("SelectDomElements evaluates the unmatched selector")
      val result = _success(DomExtraction.selectDomElements(request))

      Then("the empty result carries the stable no_match diagnostic kind")
      result.elements shouldBe empty
      result.diagnostics should have size 1
      result.diagnostics.head.kind.value shouldBe "no_match"
      result.diagnostics.head.selector.map(_.value) shouldBe Some("article.notice")
    }

    "report when a low-level result window omits matched elements" in {
      Given("two matching exhibition elements and a one-record result limit")
      val request = SelectDomElementsRequest(
        _museum_html,
        Some("https://museum.example/exhibitions/"),
        "article.exhibition",
        Vector.empty,
        None,
        Some(1)
      )

      When("SelectDomElements applies the bounded result window")
      val result = _success(DomExtraction.selectDomElements(request))

      Then("the partial result carries a limit_reached diagnostic")
      result.elements should have size 1
      result.diagnostics.map(_.kind.value) shouldBe Vector("limit_reached")
      result.diagnostics.head.selector.map(_.value) shouldBe Some("article.exhibition")
    }

    "support the bounded projection vocabulary without leaking DOM types" in {
      Given(
        "HTML containing attributes, nested markup, sibling sections, and JSON-LD"
      )
      val html =
        """
          |<html>
          |  <head><title>Projection Museum</title></head>
          |  <body>
          |    <section id="current">
          |      <h2 class="heading">Current <span>Exhibition</span></h2>
          |      <a class="detail" data-kind="special" href="/events/current">Details</a>
          |    </section>
          |    <p class="context">Gallery 1</p>
          |    <h2 class="next-section">Next section</h2>
          |    <script type="application/ld+json">{"name":"Structured Exhibition"}</script>
          |  </body>
          |</html>
          |""".stripMargin
      val request = SelectDomElementsRequest(
        html,
        Some("https://museum.example/"),
        "section#current",
        Vector(
          DomProjection(
            "own_title",
            DomProjectionSource.own_text,
            Some(".heading"),
            None,
            None,
            None,
            None
          ),
          DomProjection(
            "title_html",
            DomProjectionSource.html,
            Some(".heading"),
            None,
            None,
            None,
            None
          ),
          DomProjection(
            "kind",
            DomProjectionSource.attribute,
            Some("a.detail"),
            Some("data-kind"),
            None,
            None,
            None
          ),
          DomProjection(
            "nested_kind",
            DomProjectionSource.nested_attribute,
            Some("a.detail"),
            Some("data-kind"),
            None,
            None,
            None
          ),
          DomProjection(
            "page_title",
            DomProjectionSource.page_title,
            None,
            None,
            None,
            None,
            None
          ),
          DomProjection(
            "context",
            DomProjectionSource.following_siblings_text,
            None,
            None,
            Some("h2.next-section"),
            Some(2),
            None
          ),
          DomProjection(
            "json_ld",
            DomProjectionSource.json_ld_text,
            None,
            None,
            None,
            Some(1),
            None
          )
        ),
        None,
        None
      )

      When("the complete baseline projection vocabulary is evaluated")
      val result =
        _success(DomExtraction.selectDomElements(request)).elements.head

      Then(
        "the projected values remain scalar or collection values inside a CNCF Record"
      )
      result.getString("own_title") shouldBe Some("Current")
      result.getString("title_html") shouldBe Some(
        "Current <span>Exhibition</span>"
      )
      result.getString("kind") shouldBe Some("special")
      result.getString("nested_kind") shouldBe Some("special")
      result.getString("page_title") shouldBe Some("Projection Museum")
      result.getString("context") shouldBe Some("Gallery 1")
      result.getString("json_ld") shouldBe Some(
        "{\"name\":\"Structured Exhibition\"}"
      )
    }

    "extract records through an inline rule using the same DOM primitives" in {
      Given("an ArtScene-style rule with selector fallback and required fields")
      val rule = ExtractionRule(
        name = Some("artscene-basic-exhibition"),
        version = Some("1"),
        record_selectors = Vector(".missing-card", "article.exhibition"),
        selector_policy = RecordSelectorPolicy.first_non_empty,
        fields = Vector(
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
            Vector.empty
          ),
          ExtractionFieldRule(
            "source_url",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.resolved_url,
                Some("a.detail"),
                Some("href"),
                None,
                None,
                Vector.empty
              )
            ),
            Vector.empty
          )
        ),
        filters = Vector.empty,
        deduplicate_fields = Vector("source_url"),
        linked_detail = None
      )
      val request = ExtractRecordsRequest(
        _museum_html,
        Some("https://museum.example/exhibitions/"),
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates the inline rule")
      val result = _success(DomExtraction.extractRecords(request))

      Then("generic records and effective rule identity are returned")
      result.records should have size 2
      result.records.map(_.getString("title")) should contain allOf (
        Some("光と色の展覧会"),
        Some("次回企画展")
      )
      result.records.head.getString("source_url") shouldBe Some(
        "https://museum.example/exhibitions/light-and-color"
      )
      result.effective_rule_name.map(_.value) shouldBe Some("artscene-basic-exhibition")
      result.effective_rule_version.map(_.value) shouldBe Some("1")
      result.diagnostics shouldBe empty
    }

    "apply CNCF display-safe normalization before scraper-specific rules" in {
      Given("Japanese exhibition text containing width and spacing variants")
      val rule = ExtractionRule(
        None,
        None,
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
            Vector.empty
          )
        ),
        Vector.empty,
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        "<article><h2>  ＡＲＴ１２３　ﾊﾝｶｸ  </h2></article>",
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates its first normalization layer")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the CNCF profile supplies canonical Japanese display text")
      result.records.head.getString("title") shouldBe Some("ART123 ハンカク")
      result.field_provenance should have size 1
      val provenance = result.field_provenance.head
      provenance.getAny("record_index") shouldBe Some(0)
      provenance.getString("field_name") shouldBe Some("title")
      provenance.getString("source_kind") shouldBe Some("text")
      provenance.getString("selector") shouldBe Some("h2")
      provenance.getString("raw_value") shouldBe Some("ＡＲＴ１２３　ﾊﾝｶｸ")
      provenance.getString("normalized_value") shouldBe Some("ART123 ハンカク")
      provenance.getString("i18n_profile") shouldBe Some("display-safe-v1")
      provenance.getString("locale") shouldBe Some("ja-JP")
      provenance.getAny("i18n_transforms") shouldBe Some(
        Vector("unicode-spacing", "ja-ascii-width", "ja-katakana-width")
      )
    }

    "use sibling sections and JSON-LD through high-level field rules" in {
      Given("an exhibition heading followed by detail paragraphs and page JSON-LD")
      val html =
        """
          |<html><body>
          |  <h2 class="exhibition">Current exhibition</h2>
          |  <p>Gallery 1</p>
          |  <p>July 1 - September 30, 2026</p>
          |  <h2 class="section-end">Access</h2>
          |  <script type="application/ld+json">{"@type":"ExhibitionEvent","name":"Structured exhibition"}</script>
          |</body></html>
          |""".stripMargin
      val rule = ExtractionRule(
        Some("section-and-json-ld"),
        Some("1"),
        Vector("h2.exhibition"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "section_text",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.following_siblings_text,
                None,
                None,
                None,
                None,
                Vector(
                  RuleParameter("stop_selector", "h2"),
                  RuleParameter("max_elements", "4"),
                  RuleParameter("max_chars", "200")
                )
              )
            ),
            Vector.empty
          ),
          ExtractionFieldRule(
            "json_ld",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.json_ld_text,
                None,
                None,
                None,
                None,
                Vector(RuleParameter("max_chars", "200"))
              )
            ),
            Vector.empty
          ),
          ExtractionFieldRule(
            "json_ld_name",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.json_ld_text,
                None,
                None,
                None,
                None,
                Vector(
                  RuleParameter("path", "name"),
                  RuleParameter("schema_type", "ExhibitionEvent")
                )
              )
            ),
            Vector.empty
          )
        ),
        Vector.empty,
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        html,
        Some("https://museum.example/exhibitions/"),
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates the reusable high-level sources")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the bounded section and structured page data are returned")
      result.records should have size 1
      result.records.head.getString("section_text") shouldBe Some(
        "Gallery 1 July 1 - September 30, 2026"
      )
      result.records.head.getString("json_ld") shouldBe Some(
        "{\"@type\":\"ExhibitionEvent\",\"name\":\"Structured exhibition\"}"
      )
      result.records.head.getString("json_ld_name") shouldBe Some(
        "Structured exhibition"
      )
    }

    "align field provenance after deduplication and paging" in {
      Given("duplicate source records followed by one distinct exhibition")
      val rule = ExtractionRule(
        None,
        None,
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
            Vector.empty
          )
        ),
        Vector.empty,
        Vector("title"),
        None
      )
      val request = ExtractRecordsRequest(
        """
          |<article><h2>First</h2></article>
          |<article><h2>First</h2></article>
          |<article><h2>Second</h2></article>
          |""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        None,
        Some(1),
        Some(1)
      )

      When("ExtractRecords deduplicates before applying the result window")
      val result = _success(DomExtraction.extractRecords(request))

      Then("only the final record contributes index-zero provenance")
      result.records.flatMap(_.getString("title")) shouldBe Vector("Second")
      result.field_provenance should have size 1
      result.field_provenance.head.getAny("record_index") shouldBe Some(0)
      result.field_provenance.head.getString("raw_value") shouldBe Some("Second")
      result.field_provenance.head.getString("normalized_value") shouldBe Some(
        "Second"
      )
      result.rejected_field_provenance shouldBe empty
    }

    "report when a high-level result window omits accepted records" in {
      Given("two accepted records and a one-record extraction limit")
      val request = ExtractRecordsRequest(
        """
          |<article><h2>First</h2></article>
          |<article><h2>Second</h2></article>
          |""".stripMargin,
        None,
        Some(_title_rule(Vector.empty)),
        None,
        None,
        None,
        None,
        Some(1)
      )

      When("ExtractRecords applies the bounded result window")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the partial records carry a limit_reached diagnostic")
      result.records.flatMap(_.getString("title")) shouldBe Vector("First")
      result.diagnostics.map(_.kind.value) shouldBe Vector("limit_reached")
      result.rejected_field_provenance shouldBe empty
    }

    "apply ordered stop-word and empty-value normalization" in {
      Given("two exhibition headings where one contains only a removable label")
      val rule = _title_rule(
        Vector(
          NormalizationRule(
            "remove_stop_words",
            Vector(RuleParameter("value", "開催中の展覧会"))
          ),
          NormalizationRule("empty_to_null", Vector.empty)
        )
      )
      val request = ExtractRecordsRequest(
        """<article><h2>開催中の展覧会 光と色</h2></article>
          |<article><h2>開催中の展覧会</h2></article>""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords runs the normalizers in declaration order")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the useful title remains and the empty required record is rejected")
      result.records.flatMap(_.getString("title")) shouldBe Vector("光と色")
      result.diagnostics should have size 1
      result.diagnostics.head.kind.value shouldBe "field_missing"
      result.diagnostics.head.message.value should include("Required field")
      result.rejected_field_provenance should have size 1
      val rejectedprovenance = result.rejected_field_provenance.head
      rejectedprovenance.getAny("source_record_index") shouldBe Some(1)
      rejectedprovenance.getString("field_name") shouldBe Some("title")
      rejectedprovenance.getString("raw_value") shouldBe Some(
        "開催中の展覧会"
      )
      rejectedprovenance.getAny("normalized_value") shouldBe None
      rejectedprovenance.getAny("rejection_kinds") shouldBe Some(
        Vector("field_missing")
      )
    }

    "isolate normalization failures to the affected field" in {
      Given("a record with a valid title but no parseable optional date")
      val periodfield = ExtractionFieldRule(
        "period_start",
        None,
        Vector(
          FieldSourceRule(
            FieldSourceKind.text,
            None,
            None,
            None,
            None,
            Vector.empty
          )
        ),
        Vector(NormalizationRule("parse_date_range_start", Vector.empty))
      )
      val rule = _title_rule(Vector.empty).copy(
        fields = _title_rule(Vector.empty).fields :+ periodfield
      )
      val request = ExtractRecordsRequest(
        "<article><h2>Current exhibition</h2></article>",
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords normalizes the optional field")
      val optionalresult = _success(DomExtraction.extractRecords(request))

      Then("the record survives with a bounded normalization diagnostic")
      optionalresult.records.flatMap(_.getString("title")) shouldBe Vector(
        "Current exhibition"
      )
      optionalresult.records.head.getAny("period_start") shouldBe None
      optionalresult.diagnostics.map(_.kind.value) should contain(
        "normalization_error"
      )

      When("the same unparseable field is required")
      val requiredresult = _success(
        DomExtraction.extractRecords(
          request.copy(inline_rule = Some(rule.copy(
            fields = rule.fields.init :+ periodfield.copy(required = Some(true))
          )))
        )
      )

      Then("only that record is rejected and the normalization failure remains visible")
      requiredresult.records shouldBe empty
      requiredresult.diagnostics.map(_.kind.value) should contain(
        "normalization_error"
      )
    }

    "canonicalize stop-word rule values before literal removal" in {
      Given("a full-width stop word and a canonical source heading")
      val rule = _title_rule(
        Vector(
          NormalizationRule(
            "remove_stop_words",
            Vector(RuleParameter("value", "ＡＲＴ１２３"))
          )
        )
      )
      val request = ExtractRecordsRequest(
        "<article><h2>ART123 光と色</h2></article>",
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords canonicalizes the stop-word rule constant")
      val result = _success(DomExtraction.extractRecords(request))

      Then("width differences do not prevent literal removal")
      result.records.flatMap(_.getString("title")) shouldBe Vector("光と色")
    }

    "replace canonical literal text through an ordered normalizer" in {
      Given("a full-width source label and a canonical replacement rule")
      val rule = _title_rule(
        Vector(
          NormalizationRule(
            "replace_literal",
            Vector(
              RuleParameter("from", "EXHIBITION"),
              RuleParameter("to", "企画展")
            )
          )
        )
      )
      val request = ExtractRecordsRequest(
        "<article><h2>ＥＸＨＩＢＩＴＩＯＮ 光と色</h2></article>",
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords canonicalizes and replaces the literal label")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the canonical replacement becomes the stored display title")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "企画展 光と色"
      )
    }

    "normalize text case in declaration order without changing Japanese text" in {
      Given("mixed-case Latin labels alongside Japanese exhibition text")
      val lowercaserequest = ExtractRecordsRequest(
        "<article><h2>ART Scene 光と色</h2></article>",
        None,
        Some(_title_rule(Vector(NormalizationRule("lowercase", Vector.empty)))),
        None,
        None,
        None,
        None,
        None
      )
      val uppercaserequest = lowercaserequest.copy(
        inline_rule = Some(
          _title_rule(
            Vector(
              NormalizationRule("lowercase", Vector.empty),
              NormalizationRule("uppercase", Vector.empty)
            )
          )
        )
      )

      When("ExtractRecords applies locale-independent case normalizers")
      val lowercaseresult = _success(
        DomExtraction.extractRecords(lowercaserequest)
      )
      val uppercaseresult = _success(
        DomExtraction.extractRecords(uppercaserequest)
      )

      Then("Latin case changes while Japanese display text remains intact")
      lowercaseresult.records.flatMap(_.getString("title")) shouldBe Vector(
        "art scene 光と色"
      )
      uppercaseresult.records.flatMap(_.getString("title")) shouldBe Vector(
        "ART SCENE 光と色"
      )
    }

    "replace exact canonical names through an ordered alias map" in {
      Given("facility aliases containing width variants and one unmatched title")
      val rule = _title_rule(
        Vector(
          NormalizationRule(
            "alias_map",
            Vector(
              RuleParameter("from", "Ｔｈｅ National Art Center, Tokyo"),
              RuleParameter("to", "国立新美術館"),
              RuleParameter("from", "MOMAT"),
              RuleParameter("to", "東京国立近代美術館")
            )
          )
        )
      )
      val request = ExtractRecordsRequest(
        """<article><h2>The National Art Center, Tokyo</h2></article>
          |<article><h2>MOMAT</h2></article>
          |<article><h2>Unmapped Museum</h2></article>""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates canonical aliases in declaration order")
      val result = _success(DomExtraction.extractRecords(request))

      Then("exact aliases are replaced and nonmatching display text is retained")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "国立新美術館",
        "東京国立近代美術館",
        "Unmapped Museum"
      )
    }

    "remove canonical prefixes and suffixes only at field edges" in {
      Given("titles with chained width-variant labels and one internal label")
      val prefixrequest = ExtractRecordsRequest(
        """<article><h2>開催中の展覧会 光と色</h2></article>
          |<article><h2>光と開催中の展覧会と色</h2></article>""".stripMargin,
        None,
        Some(
          _title_rule(
            Vector(
              NormalizationRule(
                "remove_prefixes",
                Vector(
                  RuleParameter("value", "開催中"),
                  RuleParameter("value", "の展覧会")
                )
              )
            )
          )
        ),
        None,
        None,
        None,
        None,
        None
      )
      val suffixrequest = prefixrequest.copy(
        body = "<article><h2>光と色　開催予定　ＥＸＨＩＢＩＴＩＯＮ</h2></article>",
        inline_rule = Some(
          _title_rule(
            Vector(
              NormalizationRule(
                "remove_suffixes",
                Vector(
                  RuleParameter("value", "EXHIBITION"),
                  RuleParameter("value", "開催予定")
                )
              )
            )
          )
        )
      )

      When("ExtractRecords removes matching edges in declaration order")
      val prefixresult = _success(DomExtraction.extractRecords(prefixrequest))
      val suffixresult = _success(DomExtraction.extractRecords(suffixrequest))

      Then("chained edge labels are removed without changing internal text")
      prefixresult.records.flatMap(_.getString("title")) shouldBe Vector(
        "光と色",
        "光と開催中の展覧会と色"
      )
      suffixresult.records.flatMap(_.getString("title")) shouldBe Vector(
        "光と色"
      )
    }

    "normalize ISO dates and date-times to calendar dates" in {
      Given("an extraction rule reading ISO date values from time elements")
      val rule = ExtractionRule(
        None,
        None,
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "period_start",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.attribute,
                Some("time"),
                Some("datetime"),
                None,
                None,
                Vector.empty
              )
            ),
            Vector(NormalizationRule("parse_iso_date", Vector.empty))
          )
        ),
        Vector.empty,
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        "<article><time datetime='2026-07-13'/></article>" +
          "<article><time datetime='2026-08-01T09:30:00+09:00'/></article>",
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords applies parse_iso_date")
      val result = _success(DomExtraction.extractRecords(request))

      Then("both source forms become ISO calendar dates")
      result.records.flatMap(_.getString("period_start")) shouldBe Vector(
        "2026-07-13",
        "2026-08-01"
      )
    }

    "auto-detect exhibition dates, periods, and date-times" in {
      Given("an exhibition record containing mixed Japanese date formats")
      val textsource = (selector: String) =>
        FieldSourceRule(
          FieldSourceKind.text,
          Some(selector),
          None,
          None,
          None,
          Vector.empty
        )
      val rule = ExtractionRule(
        None,
        None,
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "announced_on",
            Some(true),
            Vector(textsource(".announced")),
            Vector(NormalizationRule("parse_date", Vector.empty))
          ),
          ExtractionFieldRule(
            "period_start",
            Some(true),
            Vector(textsource(".period")),
            Vector(NormalizationRule("parse_date_range_start", Vector.empty))
          ),
          ExtractionFieldRule(
            "period_end",
            Some(true),
            Vector(textsource(".period")),
            Vector(NormalizationRule("parse_date_range_end", Vector.empty))
          ),
          ExtractionFieldRule(
            "opens_at",
            Some(true),
            Vector(textsource(".opens")),
            Vector(NormalizationRule("parse_datetime", Vector.empty))
          )
        ),
        Vector.empty,
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        """
          |<article>
          |  <p class="announced">令和8年7月13日</p>
          |  <p class="period">2026年12月20日 - 1月15日</p>
          |  <p class="opens">2026年7月13日 午後3時30分</p>
          |</article>
          |""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        Some(
          Record.data(
            "locale" -> "ja-JP",
            "timezone" -> "Asia/Tokyo",
            "reference_date" -> "2026-07-13"
          )
        ),
        None,
        None
      )

      When("ExtractRecords applies the flexible date-time normalizers")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the boundary record contains canonical ISO values")
      result.records should have size 1
      val record = result.records.head
      record.getString("announced_on") shouldBe Some("2026-07-13")
      record.getString("period_start") shouldBe Some("2026-12-20")
      record.getString("period_end") shouldBe Some("2027-01-15")
      record.getString("opens_at") shouldBe Some("2026-07-13T15:30:00+09:00")
    }

    "diagnose malformed date values and reject parameterized date rules" in {
      Given("invalid source data and date normalizers with parameters")
      val valuerule = _title_rule(
        Vector(NormalizationRule("parse_iso_date", Vector.empty))
      )
      val parameterrule = _title_rule(
        Vector(
          NormalizationRule(
            "parse_iso_date",
            Vector(RuleParameter("format", "yyyy-MM-dd"))
          )
        )
      )
      val flexibleparameterrule = _title_rule(
        Vector(
          NormalizationRule(
            "parse_date",
            Vector(RuleParameter("format", "yyyy-MM-dd"))
          )
        )
      )
      val request = ExtractRecordsRequest(
        "<article><h2>2026-07-13garbage</h2></article>",
        None,
        Some(valuerule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates both invalid inputs")
      val valueresult = DomExtraction.extractRecords(request)
      val parameterresult = DomExtraction.extractRecords(
        request.copy(inline_rule = Some(parameterrule))
      )
      val flexibleparameterresult = DomExtraction.extractRecords(
        request.copy(inline_rule = Some(flexibleparameterrule))
      )

      Then("data errors stay record-local while invalid rule definitions fail")
      val parsedvalueresult = _success(valueresult)
      parsedvalueresult.records shouldBe empty
      parsedvalueresult.diagnostics.map(_.kind.value) should contain("normalization_error")
      parsedvalueresult.diagnostics.map(_.message.value).mkString(" ") should include(
        "parse_iso_date requires an ISO date or date-time"
      )
      parsedvalueresult.diagnostics.map(_.message.value).mkString(" ") should not include "2026-07-13garbage"
      parameterresult shouldBe a[Consequence.Failure[_]]
      flexibleparameterresult shouldBe a[Consequence.Failure[_]]
      parameterresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("parse_iso_date does not accept parameters")
      flexibleparameterresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("parse_date does not accept parameters")
    }

    "reject malformed and unknown normalization rules before extracting values" in {
      Given("normalizers that are invalid even when their field selector has no value")
      val malformedrule = _title_rule(
        Vector(NormalizationRule("remove_stop_words", Vector.empty))
      )
      val canonicalblankrule = _title_rule(
        Vector(
          NormalizationRule(
            "remove_stop_words",
            Vector(RuleParameter("value", "　"))
          )
        )
      )
      val unknownrule = _title_rule(
        Vector(NormalizationRule("unknown_normalizer", Vector.empty))
      )
      val invalidreplacementrule = _title_rule(
        Vector(
          NormalizationRule(
            "replace_literal",
            Vector(RuleParameter("from", "EXHIBITION"))
          )
        )
      )
      val parameterizedcaserule = _title_rule(
        Vector(
          NormalizationRule(
            "lowercase",
            Vector(RuleParameter("locale", "tr"))
          )
        )
      )
      val unpairedaliasrule = _title_rule(
        Vector(
          NormalizationRule(
            "alias_map",
            Vector(RuleParameter("from", "MOMAT"))
          )
        )
      )
      val duplicatealiasrule = _title_rule(
        Vector(
          NormalizationRule(
            "alias_map",
            Vector(
              RuleParameter("from", "ＭＯＭＡＴ"),
              RuleParameter("from", "MOMAT"),
              RuleParameter("to", "東京国立近代美術館"),
              RuleParameter("to", "Museum of Modern Art, Tokyo")
            )
          )
        )
      )
      val emptyaliasrule = _title_rule(
        Vector(
          NormalizationRule(
            "alias_map",
            Vector(
              RuleParameter("from", "　"),
              RuleParameter("to", "Museum")
            )
          )
        )
      )
      val emptyedgerule = _title_rule(
        Vector(
          NormalizationRule(
            "remove_prefixes",
            Vector(RuleParameter("value", "　"))
          )
        )
      )
      val invalidedgerule = _title_rule(
        Vector(
          NormalizationRule(
            "remove_suffixes",
            Vector(RuleParameter("suffix", "EXHIBITION"))
          )
        )
      )
      val malformedrequest = ExtractRecordsRequest(
        "<article><p>title is absent</p></article>",
        None,
        Some(malformedrule),
        None,
        None,
        None,
        None,
        None
      )
      val unknownrequest = malformedrequest.copy(inline_rule = Some(unknownrule))
      val canonicalblankrequest = malformedrequest.copy(
        inline_rule = Some(canonicalblankrule)
      )
      val invalidreplacementrequest = malformedrequest.copy(
        inline_rule = Some(invalidreplacementrule)
      )
      val parameterizedcaserequest = malformedrequest.copy(
        inline_rule = Some(parameterizedcaserule)
      )
      val unpairedaliasrequest = malformedrequest.copy(
        inline_rule = Some(unpairedaliasrule)
      )
      val duplicatealiasrequest = malformedrequest.copy(
        inline_rule = Some(duplicatealiasrule)
      )
      val emptyaliasrequest = malformedrequest.copy(
        inline_rule = Some(emptyaliasrule)
      )
      val emptyedgerequest = malformedrequest.copy(
        inline_rule = Some(emptyedgerule)
      )
      val invalidedgerequest = malformedrequest.copy(
        inline_rule = Some(invalidedgerule)
      )

      When("ExtractRecords validates each rule before selecting field values")
      val malformedresult = DomExtraction.extractRecords(malformedrequest)
      val unknownresult = DomExtraction.extractRecords(unknownrequest)
      val canonicalblankresult = DomExtraction.extractRecords(
        canonicalblankrequest
      )
      val invalidreplacementresult = DomExtraction.extractRecords(
        invalidreplacementrequest
      )
      val parameterizedcaseresult = DomExtraction.extractRecords(
        parameterizedcaserequest
      )
      val unpairedaliasresult = DomExtraction.extractRecords(
        unpairedaliasrequest
      )
      val duplicatealiasresult = DomExtraction.extractRecords(
        duplicatealiasrequest
      )
      val emptyaliasresult = DomExtraction.extractRecords(
        emptyaliasrequest
      )
      val emptyedgeresult = DomExtraction.extractRecords(
        emptyedgerequest
      )
      val invalidedgeresult = DomExtraction.extractRecords(
        invalidedgerequest
      )

      Then("all invalid definitions fail without depending on extracted data")
      malformedresult shouldBe a[Consequence.Failure[_]]
      malformedresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires at least one non-empty value parameter")
      canonicalblankresult shouldBe a[Consequence.Failure[_]]
      canonicalblankresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires non-empty canonical value parameters")
      unknownresult shouldBe a[Consequence.Failure[_]]
      unknownresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("Unsupported normalization kind")
      invalidreplacementresult shouldBe a[Consequence.Failure[_]]
      parameterizedcaseresult shouldBe a[Consequence.Failure[_]]
      parameterizedcaseresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("lowercase does not accept parameters")
      unpairedaliasresult shouldBe a[Consequence.Failure[_]]
      unpairedaliasresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("matching from and to parameters")
      duplicatealiasresult shouldBe a[Consequence.Failure[_]]
      duplicatealiasresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("canonical from parameters must be unique")
      emptyaliasresult shouldBe a[Consequence.Failure[_]]
      emptyaliasresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("non-empty canonical from and to parameters")
      emptyedgeresult shouldBe a[Consequence.Failure[_]]
      emptyedgeresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("non-empty canonical value parameters")
      invalidedgeresult shouldBe a[Consequence.Failure[_]]
      invalidedgeresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("accepts only value parameters")
      invalidreplacementresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires exactly one from and one to parameter")
    }

    "exclude normalized exact field values with rejection diagnostics" in {
      Given("a filter value and extracted title that differ only by Japanese width")
      val rule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "exclude_exact",
            Some("title"),
            Some("ＡＲＴ１２３"),
            Vector.empty
          )
        )
      )
      val request = ExtractRecordsRequest(
        """<article><h2>ART123</h2></article>
          |<article><h2>光と色</h2></article>""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates filters after field normalization")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the canonical match is excluded and a field diagnostic remains")
      result.records.flatMap(_.getString("title")) shouldBe Vector("光と色")
      result.diagnostics should have size 1
      result.diagnostics.head.kind.value shouldBe "record_rejected"
      result.diagnostics.head.field_name.map(_.value) shouldBe Some("title")
      result.rejected_field_provenance should have size 1
      val rejectedprovenance = result.rejected_field_provenance.head
      rejectedprovenance.getAny("source_record_index") shouldBe Some(0)
      rejectedprovenance.getString("field_name") shouldBe Some("title")
      rejectedprovenance.getString("raw_value") shouldBe Some("ART123")
      rejectedprovenance.getString("normalized_value") shouldBe Some(
        "ART123"
      )
      rejectedprovenance.getAny("rejection_kinds") shouldBe Some(
        Vector("record_rejected")
      )
    }

    "exclude records containing normalized literal field values" in {
      Given("full-width titles, repeated exclusion values, and collection fields")
      val filter = RecordFilterRule(
        "exclude_contains",
        Some("title"),
        Some("ＡＲＴ１２３"),
        Vector(RuleParameter("value", "イベント案内"))
      )
      val rule = _title_rule(Vector.empty, Vector(filter))
      val request = ExtractRecordsRequest(
        """<article><h2>特集 ＡＲＴ123 ワークショップ</h2></article>
          |<article><h2>夏のイベント案内</h2></article>
          |<article><h2>光と色の展覧会</h2></article>""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates canonical literal containment")
      val result = _success(DomExtraction.extractRecords(request))
      val collectionresult = _success(
        DomExtraction.filterRejection(
          Record.data("title" -> Vector("光と色", "イベント案内")),
          filter
        )
      )
      val missingresult = _success(
        DomExtraction.filterRejection(Record.data("other" -> "イベント案内"), filter)
      )

      Then("matching scalar and collection records are rejected without exposing values")
      result.records.flatMap(_.getString("title")) shouldBe Vector("光と色の展覧会")
      result.diagnostics should have size 2
      all(result.diagnostics.map(_.message.value)) shouldBe
        "Record rejected by exclude_contains filter"
      collectionresult.map(_.field_name.map(_.value)) shouldBe Some(Some("title"))
      missingresult shouldBe None
    }

    "include normalized text within inclusive Unicode length bounds" in {
      Given("Japanese titles and a supplementary Unicode character")
      val filter = RecordFilterRule(
        "include_length",
        Some("title"),
        None,
        Vector(
          RuleParameter("min", "2"),
          RuleParameter("max", "3")
        )
      )
      val rule = _title_rule(
        Vector.empty,
        Vector(filter)
      )
      val request = ExtractRecordsRequest(
        """<article><h2>光</h2></article>
          |<article><h2>🌟光</h2></article>
          |<article><h2>光と色</h2></article>
          |<article><h2>長すぎる展示</h2></article>""".stripMargin,
        None,
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords evaluates inclusive code-point bounds")
      val result = _success(DomExtraction.extractRecords(request))
      val collectionresult = _success(
        DomExtraction.filterRejection(
          Record.data("title" -> Vector("光", "光と色")),
          filter
        )
      )
      val missingresult = _success(
        DomExtraction.filterRejection(Record.data("other" -> "光と色"), filter)
      )

      Then("only titles within the configured Unicode length remain")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "🌟光",
        "光と色"
      )
      result.diagnostics.map(_.kind.value) shouldBe Vector(
        "record_rejected",
        "record_rejected"
      )
      collectionresult shouldBe None
      missingresult.map(_.field_name.map(_.value)) shouldBe Some(Some("title"))
    }

    "reject malformed text length filters before extracting records" in {
      Given("missing, reversed, nonnumeric, duplicate, and value-based bounds")
      val invalidfilters = Vector(
        RecordFilterRule("include_length", Some("title"), None, Vector.empty),
        RecordFilterRule(
          "include_length",
          Some("title"),
          None,
          Vector(RuleParameter("min", "4"), RuleParameter("max", "2"))
        ),
        RecordFilterRule(
          "include_length",
          Some("title"),
          None,
          Vector(RuleParameter("min", "many"))
        ),
        RecordFilterRule(
          "include_length",
          Some("title"),
          None,
          Vector(RuleParameter("max", "2"), RuleParameter("max", "3"))
        ),
        RecordFilterRule(
          "include_length",
          Some("title"),
          Some("2"),
          Vector.empty
        ),
        RecordFilterRule(
          "include_length",
          Some("title"),
          None,
          Vector(RuleParameter("min", "-1"))
        ),
        RecordFilterRule(
          "include_length",
          Some("title"),
          None,
          Vector(RuleParameter("minimum", "2"))
        )
      )
      val request = ExtractRecordsRequest(
        "<article><p>title is absent</p></article>",
        None,
        None,
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords validates every length filter definition")
      val results = invalidfilters.map { filter =>
        DomExtraction.extractRecords(
          request.copy(inline_rule = Some(_title_rule(Vector.empty, Vector(filter))))
        )
      }

      Then("all invalid bounds fail independently of source data")
      results.foreach(_ shouldBe a[Consequence.Failure[_]])
      results.map(
        _.asInstanceOf[Consequence.Failure[_]].conclusion.display
      ) should contain allOf (
        "include_length requires a min or max parameter",
        "include_length requires min to be less than or equal to max",
        "include_length min must be a non-negative integer",
        "include_length accepts at most one min and one max parameter",
        "include_length accepts min and max parameters instead of value",
        "include_length accepts only min and max parameters"
      )
    }

    "reject malformed and unknown record filters before extracting records" in {
      Given("invalid filter definitions and HTML without the target field")
      val malformedrule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "exclude_exact",
            Some("   "),
            Some("ignored"),
            Vector.empty
          )
        )
      )
      val blankvaluerule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "exclude_exact",
            Some("title"),
            Some("　"),
            Vector.empty
          )
        )
      )
      val unknownrule = _title_rule(
        Vector.empty,
        Vector(RecordFilterRule("unknown_filter", None, None, Vector.empty))
      )
      val invalidhostrule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "include_url_host",
            Some("source_url"),
            Some("https://museum.example/path"),
            Vector.empty
          )
        )
      )
      val invalidpathrule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "include_url_path_prefix",
            Some("source_url"),
            Some("https://museum.example/exhibitions"),
            Vector.empty
          )
        )
      )
      val invalidparameterrule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "exclude_prefix",
            Some("title"),
            Some("Notice"),
            Vector(RuleParameter("mode", "ignored"))
          )
        )
      )
      val blankparameterrule = _title_rule(
        Vector.empty,
        Vector(
          RecordFilterRule(
            "exclude_prefix",
            Some("title"),
            Some("Notice"),
            Vector(RuleParameter("value", "   "))
          )
        )
      )
      val malformedrequest = ExtractRecordsRequest(
        "<article><p>title is absent</p></article>",
        None,
        Some(malformedrule),
        None,
        None,
        None,
        None,
        None
      )
      val blankvaluerequest = malformedrequest.copy(inline_rule = Some(blankvaluerule))
      val unknownrequest = malformedrequest.copy(inline_rule = Some(unknownrule))

      When("ExtractRecords validates filters before DOM record extraction")
      val malformedresult = DomExtraction.extractRecords(malformedrequest)
      val blankvalueresult = DomExtraction.extractRecords(blankvaluerequest)
      val unknownresult = DomExtraction.extractRecords(unknownrequest)
      val invalidhostresult = DomExtraction.extractRecords(
        malformedrequest.copy(inline_rule = Some(invalidhostrule))
      )
      val invalidpathresult = DomExtraction.extractRecords(
        malformedrequest.copy(inline_rule = Some(invalidpathrule))
      )
      val invalidparameterresult = DomExtraction.extractRecords(
        malformedrequest.copy(inline_rule = Some(invalidparameterrule))
      )
      val blankparameterresult = DomExtraction.extractRecords(
        malformedrequest.copy(inline_rule = Some(blankparameterrule))
      )

      Then("all filter definitions fail independently of source data")
      malformedresult shouldBe a[Consequence.Failure[_]]
      malformedresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires non-empty field_name and value")
      blankvalueresult shouldBe a[Consequence.Failure[_]]
      blankvalueresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires a non-empty canonical value")
      unknownresult shouldBe a[Consequence.Failure[_]]
      unknownresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("Unsupported record filter kind")
      invalidhostresult shouldBe a[Consequence.Failure[_]]
      invalidhostresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires a DNS host")
      invalidpathresult shouldBe a[Consequence.Failure[_]]
      invalidpathresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires a raw path prefix")
      invalidparameterresult shouldBe a[Consequence.Failure[_]]
      invalidparameterresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("accepts only value parameters")
      blankparameterresult shouldBe a[Consequence.Failure[_]]
      blankparameterresult
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("requires non-empty parameter values")
    }

    "exclude records by a literal normalized field prefix" in {
      Given("resolved source URLs containing one notice path and one exhibition path")
      val rule = ExtractionRule(
        None,
        None,
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "source_url",
            Some(true),
            Vector(
              FieldSourceRule(
                FieldSourceKind.resolved_url,
                Some("a"),
                Some("href"),
                None,
                None,
                Vector.empty
              )
            ),
            Vector.empty
          )
        ),
        Vector(
          RecordFilterRule(
            "exclude_prefix",
            Some("source_url"),
            Some("https://museum.example/news/"),
            Vector.empty
          )
        ),
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        """<article><a href="/news/notice">Notice</a></article>
          |<article><a href="/exhibitions/light">Exhibition</a></article>""".stripMargin,
        Some("https://museum.example/"),
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords applies the prefix filter to resolved URLs")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the notice URL is rejected without altering the accepted URL")
      result.records.flatMap(_.getString("source_url")) shouldBe Vector(
        "https://museum.example/exhibitions/light"
      )
      result.diagnostics should have size 1
      result.diagnostics.head.message.value should include("exclude_prefix")
    }

    "include only records matching a literal normalized field prefix" in {
      Given("resolved source URLs containing exhibition and notice paths")
      val rule = ExtractionRule(
        None,
        None,
        Vector("article"),
        RecordSelectorPolicy.first_non_empty,
        Vector(
          ExtractionFieldRule(
            "source_url",
            Some(false),
            Vector(
              FieldSourceRule(
                FieldSourceKind.resolved_url,
                Some("a"),
                Some("href"),
                None,
                None,
                Vector.empty
              )
            ),
            Vector.empty
          )
        ),
        Vector(
          RecordFilterRule(
            "include_prefix",
            Some("source_url"),
            Some("https://museum.example/exhibitions/"),
            Vector.empty
          )
        ),
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        """<article><a href="/news/notice">Notice</a></article>
          |<article><a href="/exhibitions/light">Exhibition</a></article>
          |<article><span>Missing URL</span></article>""".stripMargin,
        Some("https://museum.example/"),
        Some(rule),
        None,
        None,
        None,
        None,
        None
      )

      When("ExtractRecords applies the inclusive prefix filter")
      val result = _success(DomExtraction.extractRecords(request))

      Then("only the exhibition URL remains and non-matches are diagnosed")
      result.records.flatMap(_.getString("source_url")) shouldBe Vector(
        "https://museum.example/exhibitions/light"
      )
      result.diagnostics should have size 2
      all(result.diagnostics.map(_.message.value)) should include("include_prefix")
    }

    "evaluate collection-valued filter fields element by element" in {
      Given("a repeated text field where only one value has the required prefix")
      val filter = RecordFilterRule(
        "include_prefix",
        Some("labels"),
        Some("Exhibition:"),
        Vector.empty
      )
      val matching = Record.data(
        "labels" -> Vector("Notice", "Exhibition: Light")
      )
      val nonmatching = Record.data("labels" -> Vector("Notice", "Closure"))

      When("the record filter evaluates each repeated value")
      val matchingresult = _success(
        DomExtraction.filterRejection(matching, filter)
      )
      val nonmatchingresult = _success(
        DomExtraction.filterRejection(nonmatching, filter)
      )

      Then("any matching element retains the record without stringifying the collection")
      matchingresult shouldBe None
      nonmatchingresult.map(_.message.value) should contain("Record rejected by include_prefix filter")
    }

    "filter URL fields by one exact canonical host" in {
      Given("include and exclude rules with case and trailing-dot host variants")
      val includefilter = RecordFilterRule(
        "include_url_host",
        Some("source_url"),
        Some("MUSEUM.EXAMPLE."),
        Vector.empty
      )
      val excludefilter = includefilter.copy(kind = "exclude_url_host")
      val mixed = Record.data(
        "source_url" -> Vector(
          "https://outside.example/exhibitions/one",
          "https://museum.example/exhibitions/two"
        )
      )
      val subdomain = Record.data(
        "source_url" -> "https://archive.museum.example/exhibitions/three"
      )
      val idnfilter = includefilter.copy(value = Some("xn--lt0ap3pmto.jp"))
      val unicodehost = Record.data(
        "source_url" -> "https://美術館.jp/exhibitions/four"
      )

      When("the URL filters compare canonical URI hosts")
      val included = _success(DomExtraction.filterRejection(mixed, includefilter))
      val excluded = _success(DomExtraction.filterRejection(mixed, excludefilter))
      val subdomainresult = _success(
        DomExtraction.filterRejection(subdomain, includefilter)
      )
      val idnresult = _success(
        DomExtraction.filterRejection(unicodehost, idnfilter)
      )

      Then("exact and IDN matches work without treating subdomains as exact")
      included shouldBe None
      excluded.map(_.message.value) should contain("Record rejected by exclude_url_host filter")
      subdomainresult.map(_.message.value) should contain("Record rejected by include_url_host filter")
      idnresult shouldBe None
    }

    "filter URL fields by one literal raw path prefix" in {
      Given("include and exclude rules for an exhibition path")
      val includefilter = RecordFilterRule(
        "include_url_path_prefix",
        Some("source_url"),
        Some("/exhibitions/"),
        Vector.empty
      )
      val excludefilter = includefilter.copy(kind = "exclude_url_path_prefix")
      val matching = Record.data(
        "source_url" -> Vector(
          "https://outside.example/news/notice",
          "https://museum.example/exhibitions/light?from=top"
        )
      )
      val nonmatching = Record.data(
        "source_url" -> "https://museum.example/events/light"
      )

      When("the URL filters compare only raw URI paths")
      val included = _success(DomExtraction.filterRejection(matching, includefilter))
      val excluded = _success(DomExtraction.filterRejection(matching, excludefilter))
      val nonmatchingresult = _success(
        DomExtraction.filterRejection(nonmatching, includefilter)
      )

      Then("query and host do not affect literal path-prefix matching")
      included shouldBe None
      excluded.map(_.message.value) should contain(
        "Record rejected by exclude_url_path_prefix filter"
      )
      nonmatchingresult.map(_.message.value) should contain(
        "Record rejected by include_url_path_prefix filter"
      )
    }

    "compose repeated filter values as ordered alternatives" in {
      Given("text, host, and path rules whose second value is the matching alternative")
      val textfilter = RecordFilterRule(
        "include_prefix",
        Some("title"),
        Some("Archive:"),
        Vector(RuleParameter("value", "Exhibition:"))
      )
      val hostfilter = RecordFilterRule(
        "exclude_url_host",
        Some("source_url"),
        Some("archive.example"),
        Vector(RuleParameter("value", "museum.example"))
      )
      val pathfilter = RecordFilterRule(
        "include_url_path_prefix",
        Some("source_url"),
        Some("/archive/"),
        Vector(RuleParameter("value", "/exhibitions/"))
      )
      val title = Record.data("title" -> "Exhibition: Light")
      val source = Record.data(
        "source_url" -> "https://museum.example/exhibitions/light"
      )

      When("the record filters evaluate their primary and repeated values")
      val textresult = _success(DomExtraction.filterRejection(title, textfilter))
      val hostresult = _success(DomExtraction.filterRejection(source, hostfilter))
      val pathresult = _success(DomExtraction.filterRejection(source, pathfilter))

      Then("each family applies OR semantics in declaration order")
      textresult shouldBe None
      hostresult.map(_.message.value) should contain(
        "Record rejected by exclude_url_host filter"
      )
      pathresult shouldBe None
    }

    "reject ambiguous rule sources before parsing HTML" in {
      Given("a request that supplies both an inline and named rule")
      val rule = ExtractionRule(
        None,
        None,
        Vector("article"),
        RecordSelectorPolicy.union,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        None
      )
      val request = ExtractRecordsRequest(
        "<html/>",
        None,
        Some(rule),
        Some("named-rule"),
        None,
        None,
        None,
        None
      )

      When("ExtractRecords resolves the rule source")
      val result = DomExtraction.extractRecords(request)

      Then("the request fails rather than merging rule definitions")
      result shouldBe a[Consequence.Failure[_]]
      result
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("either inline_rule or rule_name")
    }

    "return structured failures for invalid nested selectors" in {
      Given("a valid record selector with an invalid nested field selector")
      val request = SelectDomElementsRequest(
        _museum_html,
        None,
        "article.exhibition",
        Vector(
          DomProjection(
            "title",
            DomProjectionSource.nested_text,
            Some("["),
            None,
            None,
            None,
            None
          )
        ),
        None,
        None
      )

      When("SelectDomElements evaluates the nested selector")
      val result = DomExtraction.selectDomElements(request)

      Then("the selector error remains inside Consequence")
      result shouldBe a[Consequence.Failure[_]]
      result
        .asInstanceOf[Consequence.Failure[_]]
        .conclusion
        .display should include("Invalid CSS selector")
    }

    "apply the request context locale before scraper normalization" in {
      Given("a Japanese execution context and an English extraction context")
      val rule = _title_rule(Vector.empty)
      val request = ExtractRecordsRequest(
        "<html><body><article><h2>ＡＢＣ ﾐｭｰｼﾞｱﾑ</h2></article></body></html>",
        None,
        Some(rule),
        None,
        None,
        Some(
          Record.data(
            "locale" -> "en-US",
            "timezone" -> "Asia/Tokyo",
            "reference_date" -> "2026-07-13T09:30:00+09:00"
          )
        ),
        None,
        None
      )

      When("ExtractRecords applies CNCF display normalization")
      val result = _success(DomExtraction.extractRecords(request))

      Then("the request locale overrides the execution locale")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "ＡＢＣ ﾐｭｰｼﾞｱﾑ"
      )
    }

    "reject unsupported or malformed extraction context values" in {
      Given("context records with an unknown key or invalid standard values")
      val request = ExtractRecordsRequest(
        "<html><body><article/></body></html>",
        None,
        Some(_title_rule(Vector.empty)),
        None,
        None,
        None,
        None,
        None
      )
      val invalidcontexts = Vector(
        Record.data("unknown" -> "value"),
        Record.data("locale" -> "???"),
        Record.data("timezone" -> "Mars/Olympus"),
        Record.data("reference_date" -> "not-a-date"),
        Record.data("reference_date" -> "2026-07-13garbage")
      )

      When("ExtractRecords validates each context before parsing HTML")
      val results = invalidcontexts.map(context =>
        DomExtraction.extractRecords(request.copy(context = Some(context)))
      )

      Then("every invalid context fails with a structured context error")
      all(results) shouldBe a[Consequence.Failure[_]]
      all(results.map(_.asInstanceOf[Consequence.Failure[_]].conclusion.display)) should include(
        "context"
      )
    }
  }

  private def _success[A](result: Consequence[A]): A =
    result.toOption.getOrElse(fail(result.toString))

  private def _title_rule(
      normalizers: Vector[NormalizationRule],
      filters: Vector[RecordFilterRule] = Vector.empty
  ): ExtractionRule =
    ExtractionRule(
      None,
      None,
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
          normalizers
        )
      ),
      filters,
      Vector.empty,
      None
    )

  private val _museum_html =
    """
      |<html>
      |  <head><title>サンプル美術館</title></head>
      |  <body>
      |    <article class="exhibition">
      |      <h2>光と色の展覧会</h2>
      |      <p class="period">2026年7月1日 - 9月30日</p>
      |      <a class="detail" href="light-and-color">詳細</a>
      |    </article>
      |    <article class="exhibition">
      |      <h2>次回企画展</h2>
      |      <p class="period">2026年10月1日 - 12月20日</p>
      |      <a class="detail" href="next">詳細</a>
      |    </article>
      |  </body>
      |</html>
      |""".stripMargin
}
