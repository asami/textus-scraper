/*
 * @since   Jul. 13, 2026
 * @version Jul. 13, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import java.time.{LocalDate, OffsetDateTime, ZoneId}
import java.util.Locale
import org.goldenport.Consequence
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.impl.FlexibleDateTimeParser

final class FlexibleDateTimeParserSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  private val _context = FlexibleDateTimeParser.Context(
    Locale.JAPAN,
    ZoneId.of("Asia/Tokyo"),
    LocalDate.of(2026, 7, 13)
  )

  "Textus Scraper flexible date-time parser" should {
    "auto-detect common calendar date families" in {
      Given("ISO, numeric, Japanese, era, and English date text")
      val cases = Vector(
        "2026-07-13" -> LocalDate.of(2026, 7, 13),
        "2026/7/13" -> LocalDate.of(2026, 7, 13),
        "2026.7.13" -> LocalDate.of(2026, 7, 13),
        "20260713" -> LocalDate.of(2026, 7, 13),
        "2026年7月13日(月)" -> LocalDate.of(2026, 7, 13),
        "令和8年7月13日" -> LocalDate.of(2026, 7, 13),
        "July 13, 2026" -> LocalDate.of(2026, 7, 13),
        "13 Jul 2026" -> LocalDate.of(2026, 7, 13),
        "13/07/2026" -> LocalDate.of(2026, 7, 13),
        "07/13/2026" -> LocalDate.of(2026, 7, 13)
      )

      When("each value is parsed without a caller-supplied format")
      val results = cases.map { case (source, expected) =>
        _success(FlexibleDateTimeParser.parseDate(source, _context)) -> expected
      }

      Then("each value becomes the same canonical calendar date")
      results.foreach { case (actual, expected) => actual shouldBe expected }
    }

    "use the extraction locale for localized month names" in {
      Given("a French month name and an explicit French extraction locale")
      val context = _context.copy(locale = Locale.FRENCH)

      When("the parser evaluates the localized date")
      val result = _success(
        FlexibleDateTimeParser.parseDate("13 juillet 2026", context)
      )

      Then("the localized text becomes a canonical calendar date")
      result shouldBe LocalDate.of(2026, 7, 13)
    }

    "infer omitted years from the reference date without returning a past date" in {
      Given("yearless dates before and after the July reference date")

      When("the parser resolves their nearest non-past occurrence")
      val future = _success(
        FlexibleDateTimeParser.parseDate("12月1日", _context)
      )
      val nextyear = _success(
        FlexibleDateTimeParser.parseDate("1 Jun", _context)
      )

      Then("the year is retained or advanced as required")
      future shouldBe LocalDate.of(2026, 12, 1)
      nextyear shouldBe LocalDate.of(2027, 6, 1)
    }

    "parse ranges with omitted end years and cross-year periods" in {
      Given("Japanese, numeric, and English exhibition period text")
      val cases = Vector(
        "2026年12月20日 - 1月15日" ->
          (LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 15)),
        "2026/7/1 - 9/30" ->
          (LocalDate.of(2026, 7, 1), LocalDate.of(2026, 9, 30)),
        "June 10 (Wed), 2026 - September 21 (Mon), 2026" ->
          (LocalDate.of(2026, 6, 10), LocalDate.of(2026, 9, 21)),
        "20 December 2026 - 15 January 2027" ->
          (LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 15))
      )

      When("each period is parsed")
      val results = cases.map { case (source, expected) =>
        _success(FlexibleDateTimeParser.parseDateRange(source, _context)) -> expected
      }

      Then("the parser emits ordered canonical boundaries")
      results.foreach { case (actual, (start, end)) =>
        actual.start shouldBe start
        actual.end shouldBe end
      }
    }

    "parse local, offset, RFC, and epoch date-times" in {
      Given("representative machine and human date-time text")
      val expected = OffsetDateTime.parse("2026-07-13T09:30:00+09:00")
      val cases = Vector(
        "2026-07-13T09:30:00+09:00",
        "2026/07/13 09:30",
        "2026年7月13日 午前9時30分",
        "July 13, 2026 9:30 AM",
        "13 July 2026 9:30",
        "Mon, 13 Jul 2026 00:30:00 GMT",
        "1783902600",
        "1783902600000"
      )

      When("each value is parsed in the extraction timezone")
      val results = cases.map(
        FlexibleDateTimeParser.parseDateTime(_, _context)
      ).map(_success)

      Then("all values identify the same instant")
      results.foreach(_.toInstant shouldBe expected.toInstant)
    }

    "reject ambiguous and impossible dates without echoing source data" in {
      Given("an ambiguous year-last numeric date and an impossible date")
      val ambiguous = FlexibleDateTimeParser.parseDate("07/08/2026", _context)
      val impossible = FlexibleDateTimeParser.parseDate("2026年2月30日", _context)

      When("the parser cannot establish one valid calendar date")
      val failures = Vector(ambiguous, impossible)

      Then("both values fail through bounded diagnostics")
      all(failures) shouldBe a[Consequence.Failure[_]]
      val messages = failures.map(
        _.asInstanceOf[Consequence.Failure[_]].conclusion.display
      )
      all(messages) should include("parse_date")
      messages.mkString(" ") should not include "07/08/2026"
      messages.mkString(" ") should not include "2026年2月30日"
    }
  }

  private def _success[A](result: Consequence[A]): A =
    result.toOption.getOrElse(fail(result.toString))
}
