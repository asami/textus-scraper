/*
 * @since   Jul. 13, 2026
 * @version Jul. 20, 2026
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
          (LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 15)),
        "2026/04/01(水) 〜 2026/06/07(日)" ->
          (LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 7)),
        "December 15 - January 20, 2027" ->
          (LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 20)),
        "2026.6.6［土］－ 2026.8.30［日］" ->
          (LocalDate.of(2026, 6, 6), LocalDate.of(2026, 8, 30)),
        "2026-07-18~2026-12-06" ->
          (LocalDate.of(2026, 7, 18), LocalDate.of(2026, 12, 6)),
        "2026/10/03 SAT 2026/12/27 SUN" ->
          (LocalDate.of(2026, 10, 3), LocalDate.of(2026, 12, 27)),
        "2026/10/03 Saturday 2026/12/27 Sunday" ->
          (LocalDate.of(2026, 10, 3), LocalDate.of(2026, 12, 27)),
        "June 16, 2026 (Tue)-August 23, 2026 (Sun)" ->
          (LocalDate.of(2026, 6, 16), LocalDate.of(2026, 8, 23)),
        "2026年5月20日（水）ー7月12日（日）" ->
          (LocalDate.of(2026, 5, 20), LocalDate.of(2026, 7, 12)),
        "6月30日（火）～9月4日（金）" ->
          (LocalDate.of(2026, 6, 30), LocalDate.of(2026, 9, 4))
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

    "remove one recognized period while preserving surrounding title text" in {
      Given("an English exhibition title with one recognized period")
      val source =
        "Now on View Picasso June 10 (Wed), 2026 - September 21 (Mon), 2026 Gallery 1"

      When("the period is removed")
      val result = _success(
        FlexibleDateTimeParser.removeDateRange(source, _context)
      )

      Then("the surrounding title text remains")
      result shouldBe "Now on View Picasso Gallery 1"
    }

    "remove a yearless Japanese period while preserving surrounding title text" in {
      Given("a Japanese exhibition title with a yearless recognized period")
      val source = "夏の展示 6月30日（火）～9月4日（金） ギャラリー1"

      When("the yearless Japanese period is removed")
      val result = _success(
        FlexibleDateTimeParser.removeDateRange(source, _context)
      )

      Then("the surrounding title text remains")
      result shouldBe "夏の展示 ギャラリー1"
    }

    "accept one boundary parser for ranges, ISO dates, and epoch values" in {
      Given("range, ISO date, and epoch inputs")

      When("the parser resolves the requested boundary")
      val rangestart = _success(
        FlexibleDateTimeParser.parseDateOrRangeBoundary(
          "2026年7月18日 - 12月6日",
          _context,
          start = true
        )
      )
      val rangeend = _success(
        FlexibleDateTimeParser.parseDateOrRangeBoundary(
          "2026年7月18日 - 12月6日",
          _context,
          start = false
        )
      )
      val iso = _success(
        FlexibleDateTimeParser.parseDateOrRangeBoundary(
          "2026-09-13",
          _context,
          start = false
        )
      )
      val epoch = _success(
        FlexibleDateTimeParser.parseDateOrRangeBoundary(
          "1786460400",
          _context,
          start = false
        )
      )

      Then("each input yields its canonical date")
      rangestart shouldBe LocalDate.of(2026, 7, 18)
      rangeend shouldBe LocalDate.of(2026, 12, 6)
      iso shouldBe LocalDate.of(2026, 9, 13)
      epoch shouldBe LocalDate.of(2026, 8, 12)
    }

    "preserve title text when no date range is present" in {
      Given("a title without a recognizable date range")
      val source = "開催中 企画展 ピカソ meets ポール・スミス 遊び心の冒険へ"

      When("date range removal is applied")
      val result = _success(
        FlexibleDateTimeParser.removeDateRange(source, _context)
      )

      Then("the title remains unchanged")
      result shouldBe source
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
