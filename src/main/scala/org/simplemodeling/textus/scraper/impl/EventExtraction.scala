/*
 * @since   Jul. 13, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import org.goldenport.record.Record
import org.simplemodeling.textus.scraper.datatype.*
import org.simplemodeling.textus.scraper.value.{ExtractionFieldRule, ExtractionRule, FieldSourceKind, FieldSourceRule, NormalizationRule, RecordSelectorPolicy, ScrapedEvent}

private[scraper] object EventExtraction {
  def compatibilityRule(selectors: Vector[String]): ExtractionRule =
    ExtractionRule(
      name = Some(ExtractionRuleName("extract-events-compatibility")),
      version = Some(ExtractionRuleVersion("1")),
      record_selectors =
        (if (selectors.nonEmpty) selectors
         else Vector("article.event", "article.exhibition", ".event", ".exhibition")).map(CssSelector.apply),
      selector_policy = RecordSelectorPolicy.first_non_empty,
      fields = Vector(
        _text_field(
          "title",
          "[itemprop=name], .event-title, .exhibition-title, .title, h1, h2, h3",
          Vector.empty
        ),
        _text_field(
          "period_start",
          ".period, .date, [data-period]",
          Vector(NormalizationRule(NormalizationKind("parse_date_range_start"), Vector.empty))
        ),
        _text_field(
          "period_end",
          ".period, .date, [data-period]",
          Vector(NormalizationRule(NormalizationKind("parse_date_range_end"), Vector.empty))
        ),
        ExtractionFieldRule(
          ScrapedFieldName("source_url"),
          Some(false),
          Vector(
            FieldSourceRule(
              FieldSourceKind.resolved_url,
              Some(CssSelector("a[href]")),
              Some(HtmlAttributeName("href")),
              None,
              None,
              Vector.empty
            )
          ),
          Vector.empty
        ),
        _text_field(
          "description",
          ".description, .summary",
          Vector.empty,
          required = false
        )
      ),
      filters = Vector.empty,
      deduplicate_fields = Vector("source_url", "title", "period_start", "period_end").map(ScrapedFieldName.apply),
      linked_detail = None
    )

  def events(records: Vector[Record]): Vector[ScrapedEvent] =
    records.flatMap { record =>
      for {
        title <- record.getString("title").filter(_.nonEmpty)
        periodstart <- record.getString("period_start").filter(_.nonEmpty)
        periodend <- record.getString("period_end").filter(_.nonEmpty)
      } yield ScrapedEvent(
        ScrapedEventTitle(title),
        ScrapedEventDate(periodstart),
        ScrapedEventDate(periodend),
        record.getString("source_url").filter(_.nonEmpty).map(ScrapeUrl.apply),
        record.getString("description").filter(_.nonEmpty).map(ScrapedEventDescription.apply)
      )
    }

  private def _text_field(
      name: String,
      selector: String,
      normalizers: Vector[NormalizationRule],
      required: Boolean = true
  ): ExtractionFieldRule =
    ExtractionFieldRule(
      ScrapedFieldName(name),
      Some(required),
      Vector(
        FieldSourceRule(
          FieldSourceKind.text,
          Some(CssSelector(selector)),
          None,
          None,
          None,
          Vector.empty
        )
      ),
      normalizers
    )
}
