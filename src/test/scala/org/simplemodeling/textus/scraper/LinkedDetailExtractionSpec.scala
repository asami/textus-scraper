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
import org.simplemodeling.textus.scraper.impl.{DomExtraction, ScrapeErrorKind, StaticSourceLoader}
import org.simplemodeling.textus.scraper.value.*

final class LinkedDetailExtractionSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  "Textus Scraper linked-detail extraction" should {
    "merge detail fields and retain their source provenance" in {
      Given("a list record linked to one same-origin exhibition detail page")
      given ExecutionContext = ExecutionContext.create()
      val request = _request(
        _list_html(Vector("one" -> "List title")),
        _rule(FieldMergePolicy.detail_overrides)
      )
      val detailurl = "https://museum.example/detail/one"
      val loader = _loader(
        Map(detailurl -> _detail_html("Official title", "2026年7月1日 - 9月30日"))
      )

      When("ExtractRecords applies the linked detail rule")
      val result = _success(
        DomExtraction.extractRecords(request, Some(loader))
      )

      Then("detail values override matching list values and parent-only fields remain")
      result.records should have size 1
      val record = result.records.head
      record.getString("title") shouldBe Some("Official title")
      record.getString("list_label") shouldBe Some("List title")
      record.getString("period_start") shouldBe Some("2026-07-01")
      record.getString("period_end") shouldBe Some("2026-09-30")
      result.diagnostics shouldBe empty

      And("provenance identifies parent and linked-detail field origins")
      val provenance = result.field_provenance
      provenance.find(_.getString("field_name").contains("title"))
        .flatMap(_.getString("origin")) shouldBe Some("linked_detail")
      provenance.find(_.getString("field_name").contains("title"))
        .flatMap(_.getString("source_url")) shouldBe Some(detailurl)
      provenance.find(_.getString("field_name").contains("list_label"))
        .flatMap(_.getString("origin")) shouldBe Some("parent")
    }

    "expand one parent link into every accepted detail record" in {
      Given("one schedule link whose detail page contains two exhibitions")
      given ExecutionContext = ExecutionContext.create()
      val request = _request(
        _list_html(Vector("schedule" -> "Annual schedule")),
        _rule(FieldMergePolicy.detail_overrides)
      )
      val detailurl = "https://museum.example/detail/schedule"
      val loader = _loader(
        Map(
          detailurl ->
            (_detail_html("Autumn exhibition", "2026年9月5日 - 11月8日") +
              _detail_html("Winter exhibition", "2026年11月21日 - 2027年1月17日"))
        )
      )

      When("ExtractRecords follows the schedule link")
      val result = _success(
        DomExtraction.extractRecords(request, Some(loader))
      )

      Then("each detail record is merged with the parent independently")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "Autumn exhibition",
        "Winter exhibition"
      )
      result.records.flatMap(_.getString("period_start")) shouldBe Vector(
        "2026-09-05",
        "2026-11-21"
      )
      result.records.flatMap(_.getString("list_label")) shouldBe Vector(
        "Annual schedule",
        "Annual schedule"
      )
    }

    "preserve usable records when one linked page fails" in {
      Given("two list records whose second detail page has a network failure")
      given ExecutionContext = ExecutionContext.create()
      val firsturl = "https://museum.example/detail/one"
      val secondurl = "https://museum.example/detail/two"
      val request = _request(
        _list_html(Vector("one" -> "First list title", "two" -> "Second list title")),
        _rule(FieldMergePolicy.detail_overrides)
      )
      val loader: String => StaticSourceLoader.Result = {
        case `firsturl` =>
          StaticSourceLoader.Loaded(
            firsturl,
            200,
            _detail_html("First official title", "2026-07-01 - 2026-09-30")
          )
        case `secondurl` =>
          StaticSourceLoader.Failed(
            ScrapeErrorKind.NetworkError,
            "planned detail timeout"
          )
        case url =>
          StaticSourceLoader.Failed(
            ScrapeErrorKind.SourceError,
            s"unexpected detail URL: $url"
          )
      }

      When("ExtractRecords evaluates both linked pages")
      val result = _success(
        DomExtraction.extractRecords(request, Some(loader))
      )

      Then("the successful detail is merged and the failed parent remains usable")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "First official title",
        "Second list title"
      )

      And("the failed page is reported with stable source and parent identity")
      result.diagnostics should have size 1
      val diagnostic = result.diagnostics.head
      diagnostic.kind.value shouldBe "network_error"
      diagnostic.source_url.map(_.value) shouldBe Some(secondurl)
      diagnostic.record_index shouldBe Some(1)
      diagnostic.message.value should include("planned detail timeout")
    }

    "reject cross-origin detail links before invoking the source loader" in {
      Given("a list record linked to an external host")
      given ExecutionContext = ExecutionContext.create()
      val body =
        "<article><h2>List title</h2><a class='detail' href='https://external.example/detail'>Detail</a></article>"
      val request = _request(body, _rule(FieldMergePolicy.detail_overrides))
      var loadercalled = false
      val loader: String => StaticSourceLoader.Result = url => {
        loadercalled = true
        StaticSourceLoader.Failed(
          ScrapeErrorKind.SourceError,
          s"unexpected load: $url"
        )
      }

      When("ExtractRecords validates the linked URL")
      val result = _success(
        DomExtraction.extractRecords(request, Some(loader))
      )

      Then("the parent remains and the external page is not loaded")
      result.records.flatMap(_.getString("title")) shouldBe Vector("List title")
      loadercalled shouldBe false
      result.diagnostics.map(_.kind.value) shouldBe Vector("source_error")
      result.diagnostics.head.record_index shouldBe Some(0)
    }

    "bound linked-page acquisition without dropping later parent records" in {
      Given("two unique detail links and a one-page linked-detail limit")
      given ExecutionContext = ExecutionContext.create()
      val request = _request(
        _list_html(Vector("one" -> "First list title", "two" -> "Second list title")),
        _rule(FieldMergePolicy.parent_overrides, maxpages = Some(1))
      )
      var loadedurls = Vector.empty[String]
      val loader: String => StaticSourceLoader.Result = url => {
        loadedurls = loadedurls :+ url
        StaticSourceLoader.Loaded(
          url,
          200,
          _detail_html("Detail title", "2026-07-01 - 2026-09-30")
        )
      }

      When("ExtractRecords reaches the configured detail-page bound")
      val result = _success(
        DomExtraction.extractRecords(request, Some(loader))
      )

      Then("only one page is loaded and both parent records remain")
      loadedurls shouldBe Vector("https://museum.example/detail/one")
      result.records.flatMap(_.getString("title")) shouldBe Vector(
        "First list title",
        "Second list title"
      )
      result.diagnostics.map(_.kind.value) shouldBe Vector("limit_reached")
      result.diagnostics.head.record_index shouldBe Some(1)
    }
  }

  private def _request(
      body: String,
      rule: ExtractionRule
  ): ExtractRecordsRequest =
    ExtractRecordsRequest(
      body,
      Some("https://museum.example/exhibitions/"),
      Some(rule),
      None,
      None,
      Some(
        org.goldenport.record.Record.data(
          "locale" -> "ja-JP",
          "timezone" -> "Asia/Tokyo",
          "reference_date" -> "2026-07-13"
        )
      ),
      None,
      None
    )

  private def _rule(
      mergepolicy: FieldMergePolicy,
      maxpages: Option[Int] = None
  ): ExtractionRule =
    ExtractionRule(
      name = Some("linked-exhibition"),
      version = Some("1"),
      record_selectors = Vector("article"),
      selector_policy = RecordSelectorPolicy.first_non_empty,
      fields = Vector(
        _text_field("title", "h2", required = true),
        _text_field("list_label", "h2", required = true),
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
      deduplicate_fields = Vector(
        "source_url",
        "title",
        "period_start",
        "period_end"
      ),
      linked_detail = Some(
        LinkedDetailRule(
          link_field = "source_url",
          record_selectors = Vector("main"),
          selector_policy = RecordSelectorPolicy.first_non_empty,
          fields = Vector(
            _text_field("title", "h1", required = true),
            _period_field("period_start", "parse_date_range_start"),
            _period_field("period_end", "parse_date_range_end")
          ),
          filters = Vector.empty,
          merge_policy = mergepolicy,
          max_pages = maxpages,
          allowed_path_prefixes = Vector("/detail/")
        )
      )
    )

  private def _text_field(
      name: String,
      selector: String,
      required: Boolean
  ): ExtractionFieldRule =
    ExtractionFieldRule(
      name,
      Some(required),
      Vector(
        FieldSourceRule(
          FieldSourceKind.text,
          Some(selector),
          None,
          None,
          None,
          Vector.empty
        )
      ),
      Vector.empty
    )

  private def _period_field(
      name: String,
      normalizer: String
  ): ExtractionFieldRule =
    ExtractionFieldRule(
      name,
      Some(true),
      Vector(
        FieldSourceRule(
          FieldSourceKind.text,
          Some(".period"),
          None,
          None,
          None,
          Vector.empty
        )
      ),
      Vector(NormalizationRule(normalizer, Vector.empty))
    )

  private def _loader(
      routes: Map[String, String]
  ): String => StaticSourceLoader.Result =
    url =>
      routes.get(url)
        .map(StaticSourceLoader.Loaded(url, 200, _))
        .getOrElse(
          StaticSourceLoader.Failed(
            ScrapeErrorKind.SourceError,
            s"fixture page not found: $url"
          )
        )

  private def _success[A](result: Consequence[A]): A =
    result.toOption.getOrElse(fail(result.toString))

  private def _list_html(entries: Vector[(String, String)]): String =
    entries.map { case (slug, title) =>
      s"<article><h2>$title</h2><a class='detail' href='/detail/$slug'>Detail</a></article>"
    }.mkString

  private def _detail_html(title: String, period: String): String =
    s"<main><h1>$title</h1><p class='period'>$period</p></main>"
}
