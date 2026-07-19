/*
 * @since   Jul. 13, 2026
 * @version Jul. 20, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import java.time.{Instant, LocalDate, LocalDateTime, OffsetDateTime, ZoneId, ZonedDateTime}
import java.time.format.{DateTimeFormatter, ResolverStyle}
import java.util.Locale
import scala.util.Try
import scala.util.matching.Regex
import org.goldenport.Consequence

private[scraper] object FlexibleDateTimeParser {
  final case class Context(
      locale: Locale,
      timezone: ZoneId,
      referenceDate: LocalDate
  )

  final case class DateRange(start: LocalDate, end: LocalDate)

  private final case class DateParts(
      year: Option[Int],
      month: Int,
      day: Int
  )

  private val _weekday = raw"""(?:\s*[\(（\[［][^\)）\]］]*[\)）\]］])?"""
  private val _range_separator = raw"""(?:[-－ー–—~〜～]|から|(?i:to))"""
  private val _japanese_range =
    raw"""(\d{4})年\s*(\d{1,2})月\s*(\d{1,2})日${_weekday}\s*${_range_separator}\s*(?:(\d{4})年\s*)?(\d{1,2})月\s*(\d{1,2})日${_weekday}""".r
  private val _japanese_yearless_range =
    raw"""(\d{1,2})月\s*(\d{1,2})日${_weekday}\s*${_range_separator}\s*(\d{1,2})月\s*(\d{1,2})日${_weekday}""".r
  private val _numeric_range =
    raw"""(\d{4})[./-](\d{1,2})[./-](\d{1,2})${_weekday}\s*${_range_separator}\s*(?:(\d{4})[./-])?(\d{1,2})[./-](\d{1,2})${_weekday}""".r
  private val _latin_weekday =
    raw"""(?:\s+(?i:mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?))?"""
  private val _numeric_implicit_range =
    raw"""(\d{4})[./-](\d{1,2})[./-](\d{1,2})${_weekday}${_latin_weekday}\s+(\d{4})[./-](\d{1,2})[./-](\d{1,2})${_weekday}${_latin_weekday}""".r
  private val _english_range =
    raw"""(?i)([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?${_weekday},?\s+(\d{4})${_weekday}\s*${_range_separator}\s*([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?${_weekday}(?:,?\s+(\d{4}))?${_weekday}""".r
  private val _english_day_first_range =
    raw"""(?i)(\d{1,2})(?:st|nd|rd|th)?\s+([a-z]+)\s+(\d{4})${_weekday}\s*${_range_separator}\s*(\d{1,2})(?:st|nd|rd|th)?\s+([a-z]+)(?:\s+(\d{4}))?${_weekday}""".r
  private val _english_end_year_range =
    raw"""(?i)([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?${_weekday}\s*${_range_separator}\s*([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?${_weekday},?\s+(\d{4})${_weekday}""".r
  private val _japanese_date =
    raw"""(\d{4})年\s*(\d{1,2})月\s*(\d{1,2})日""".r
  private val _japanese_date_without_year =
    raw"""(?<!\d年)(\d{1,2})月\s*(\d{1,2})日""".r
  private val _numeric_date =
    raw"""(?<!\d)(\d{4})[./-](\d{1,2})[./-](\d{1,2})(?!\d)""".r
  private val _compact_date = raw"""(?<!\d)(\d{4})(\d{2})(\d{2})(?!\d)""".r
  private val _numeric_year_last_date =
    raw"""(?<!\d)(\d{1,2})[./-](\d{1,2})[./-](\d{4})(?!\d)""".r
  private val _japanese_era_date =
    raw"""(令和|平成|昭和)\s*(元|\d{1,2})年\s*(\d{1,2})月\s*(\d{1,2})日""".r
  private val _english_date =
    raw"""(?i)([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?(?:\s*[\(（][^\)）]*[\)）])?,?\s+(\d{4})""".r
  private val _english_day_first_date =
    raw"""(?i)(\d{1,2})(?:st|nd|rd|th)?\s+([a-z]+)\s+(\d{4})""".r
  private val _english_date_without_year =
    raw"""(?i)([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?""".r
  private val _english_day_first_date_without_year =
    raw"""(?i)(\d{1,2})(?:st|nd|rd|th)?\s+([a-z]+)""".r
  private val _japanese_datetime =
    raw"""(\d{4})年\s*(\d{1,2})月\s*(\d{1,2})日(?:\s*[\(（][^\)）]*[\)）])?\s*(午前|午後)?\s*(\d{1,2})(?::|時)\s*(\d{1,2})(?:(?::|分)\s*(\d{1,2}))?""".r
  private val _numeric_datetime =
    raw"""(?<!\d)(\d{4})[./-](\d{1,2})[./-](\d{1,2})[ T](\d{1,2}):(\d{2})(?::(\d{2}))?(?!\d)""".r
  private val _english_datetime =
    raw"""(?i)([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(am|pm)?""".r
  private val _english_day_first_datetime =
    raw"""(?i)(\d{1,2})(?:st|nd|rd|th)?\s+([a-z]+)\s+(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(am|pm)?""".r
  private val _epoch = raw"""\d{10}|\d{13}""".r
  private val _localized_date_patterns = Vector(
    "d MMMM uuuu",
    "d MMM uuuu",
    "MMMM d, uuuu",
    "MMM d, uuuu",
    "MMMM d uuuu",
    "MMM d uuuu"
  )

  private val _months = Map(
    "january" -> 1,
    "jan" -> 1,
    "february" -> 2,
    "feb" -> 2,
    "march" -> 3,
    "mar" -> 3,
    "april" -> 4,
    "apr" -> 4,
    "may" -> 5,
    "june" -> 6,
    "jun" -> 6,
    "july" -> 7,
    "jul" -> 7,
    "august" -> 8,
    "aug" -> 8,
    "september" -> 9,
    "sep" -> 9,
    "sept" -> 9,
    "october" -> 10,
    "oct" -> 10,
    "november" -> 11,
    "nov" -> 11,
    "december" -> 12,
    "dec" -> 12
  )

  def parseDate(
      source: String,
      context: Context
  ): Consequence[LocalDate] = {
    val text = source.trim
    _strict_date(text)
      .orElse(_matched_date(_japanese_date, text, context, _japanese_parts))
      .orElse(_matched_date(_japanese_era_date, text, context, _japanese_era_parts))
      .orElse(_matched_date(_numeric_date, text, context, _numeric_parts))
      .orElse(_matched_date(_compact_date, text, context, _numeric_parts))
      .orElse(
        _matched_date(
          _numeric_year_last_date,
          text,
          context,
          _numeric_year_last_parts
        )
      )
      .orElse(_matched_date(_english_date, text, context, _english_parts))
      .orElse(
        _matched_date(
          _english_day_first_date,
          text,
          context,
          _english_day_first_parts
        )
      )
      .orElse(_localized_date(text, context))
      .orElse(
        _matched_date(
          _japanese_date_without_year,
          text,
          context,
          _japanese_yearless_parts
        )
      )
      .orElse(
        _matched_date(
          _english_date_without_year,
          text,
          context,
          _english_yearless_parts
        )
      )
      .orElse(
        _matched_date(
          _english_day_first_date_without_year,
          text,
          context,
          _english_day_first_yearless_parts
        )
      )
      .map(Consequence.success)
      .getOrElse(
        Consequence.resourceInvalid(
          "parse_date could not identify a supported unambiguous date"
        )
      )
  }

  def parseDateRange(
      source: String,
      context: Context
  ): Consequence[DateRange] = {
    val text = source.trim
    val parsed =
      _matched_range(_japanese_range, text, context, _japanese_range_parts)
        .orElse(_matched_range(
          _japanese_yearless_range,
          text,
          context,
          _japanese_yearless_range_parts
        ))
        .orElse(_matched_range(_numeric_range, text, context, _numeric_range_parts))
        .orElse(
          _matched_range(
            _numeric_implicit_range,
            text,
            context,
            _numeric_range_parts
          )
        )
        .orElse(_matched_range(_english_range, text, context, _english_range_parts))
        .orElse(
          _matched_range(
            _english_end_year_range,
            text,
            context,
            _english_end_year_range_parts
          )
        )
        .orElse(
          _matched_range(
            _english_day_first_range,
            text,
            context,
            _english_day_first_range_parts
          )
        )
    parsed
      .map(Consequence.success)
      .getOrElse(
        Consequence.resourceInvalid(
          "parse_date_range could not identify a supported unambiguous date range"
        )
      )
  }

  def parseDateOrRangeBoundary(
      source: String,
      context: Context,
      start: Boolean
  ): Consequence[LocalDate] =
    parseDateRange(source, context).toOption
      .map(range => if (start) range.start else range.end)
      .orElse(
        parseDateTime(source, context).toOption.map(
          _.atZoneSameInstant(context.timezone).toLocalDate
        )
      )
      .orElse(parseDate(source, context).toOption)
      .map(Consequence.success)
      .getOrElse(
        Consequence.resourceInvalid(
          "parse_date_or_range could not identify a supported date or date range"
        )
      )

  def removeDateRange(
      source: String,
      context: Context
  ): Consequence[String] = {
    val text = source.trim
    val matched =
      _matched_range_source(_japanese_range, text, context, _japanese_range_parts)
        .orElse(_matched_range_source(
          _japanese_yearless_range,
          text,
          context,
          _japanese_yearless_range_parts
        ))
        .orElse(_matched_range_source(_numeric_range, text, context, _numeric_range_parts))
        .orElse(_matched_range_source(
          _numeric_implicit_range,
          text,
          context,
          _numeric_range_parts
        ))
        .orElse(_matched_range_source(_english_range, text, context, _english_range_parts))
        .orElse(_matched_range_source(
          _english_end_year_range,
          text,
          context,
          _english_end_year_range_parts
        ))
        .orElse(_matched_range_source(
          _english_day_first_range,
          text,
          context,
          _english_day_first_range_parts
        ))
    matched
      .map { range =>
        Consequence.success(
          (text.take(range.start) + " " + text.drop(range.end))
            .replaceAll("\\s+", " ")
            .trim
        )
      }
      .getOrElse(Consequence.success(text))
  }

  def parseDateTime(
      source: String,
      context: Context
  ): Consequence[OffsetDateTime] = {
    val text = source.trim
    _strict_datetime(text, context)
      .orElse(_epoch_datetime(text, context))
      .orElse(_matched_datetime(_japanese_datetime, text, context, _japanese_datetime_parts))
      .orElse(_matched_datetime(_numeric_datetime, text, context, _numeric_datetime_parts))
      .orElse(_matched_datetime(_english_datetime, text, context, _english_datetime_parts))
      .orElse(
        _matched_datetime(
          _english_day_first_datetime,
          text,
          context,
          _english_day_first_datetime_parts
        )
      )
      .map(Consequence.success)
      .getOrElse(
        Consequence.resourceInvalid(
          "parse_datetime could not identify a supported unambiguous date-time"
        )
      )
  }

  private def _strict_date(text: String): Option[LocalDate] =
    Try(LocalDate.parse(text)).toOption

  private def _localized_date(
      text: String,
      context: Context
  ): Option[LocalDate] =
    _localized_date_patterns.iterator
      .flatMap(pattern =>
        Try(
          LocalDate.parse(
            text,
            DateTimeFormatter
              .ofPattern(pattern, context.locale)
              .withResolverStyle(ResolverStyle.STRICT)
          )
        ).toOption
      )
      .take(1)
      .toVector
      .headOption

  private def _strict_datetime(
      text: String,
      context: Context
  ): Option[OffsetDateTime] =
    Try(OffsetDateTime.parse(text)).toOption
      .orElse(Try(ZonedDateTime.parse(text).toOffsetDateTime).toOption)
      .orElse(
        Try(
          ZonedDateTime
            .parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
            .toOffsetDateTime
        ).toOption
      )
      .orElse(
        Try(LocalDateTime.parse(text)).toOption.map(
          _.atZone(context.timezone).toOffsetDateTime
        )
      )

  private def _epoch_datetime(
      text: String,
      context: Context
  ): Option[OffsetDateTime] =
    if (_epoch.matches(text))
      Try {
        val epoch = text.toLong
        val instant =
          if (text.length == 10) Instant.ofEpochSecond(epoch)
          else Instant.ofEpochMilli(epoch)
        instant.atZone(context.timezone).toOffsetDateTime
      }.toOption
    else
      None

  private def _matched_date(
      pattern: Regex,
      text: String,
      context: Context,
      parts: Regex.Match => Option[DateParts]
  ): Option[LocalDate] =
    pattern.findFirstMatchIn(text).flatMap(parts).flatMap(_resolve_date(_, context))

  private def _matched_range(
      pattern: Regex,
      text: String,
      context: Context,
      parts: Regex.Match => Option[(DateParts, DateParts)]
  ): Option[DateRange] =
    pattern.findFirstMatchIn(text).flatMap(parts).flatMap { case (start, end) =>
      _resolve_range(start, end, context)
    }

  private def _matched_range_source(
      pattern: Regex,
      text: String,
      context: Context,
      parts: Regex.Match => Option[(DateParts, DateParts)]
  ): Option[Regex.Match] =
    pattern.findFirstMatchIn(text).filter { matched =>
      parts(matched).flatMap { case (start, end) =>
        _resolve_range(start, end, context)
      }.nonEmpty
    }

  private def _matched_datetime(
      pattern: Regex,
      text: String,
      context: Context,
      parts: Regex.Match => Option[LocalDateTime]
  ): Option[OffsetDateTime] =
    pattern
      .findFirstMatchIn(text)
      .flatMap(parts)
      .map(_.atZone(context.timezone).toOffsetDateTime)

  private def _japanese_parts(m: Regex.Match): Option[DateParts] =
    _parts(Some(m.group(1)), m.group(2), m.group(3))

  private def _japanese_yearless_parts(m: Regex.Match): Option[DateParts] =
    _parts(None, m.group(1), m.group(2))

  private def _japanese_era_parts(m: Regex.Match): Option[DateParts] =
    for {
      erayear <- if (m.group(2) == "元") Some(1) else m.group(2).toIntOption
      year <- _western_year(m.group(1), erayear)
      parts <- _parts(Some(year.toString), m.group(3), m.group(4))
    } yield parts

  private def _numeric_parts(m: Regex.Match): Option[DateParts] =
    _parts(Some(m.group(1)), m.group(2), m.group(3))

  private def _numeric_year_last_parts(m: Regex.Match): Option[DateParts] = {
    val first = m.group(1).toIntOption
    val second = m.group(2).toIntOption
    (first, second) match {
      case (Some(day), Some(month)) if day > 12 && month <= 12 =>
        _parts(Some(m.group(3)), month.toString, day.toString)
      case (Some(month), Some(day)) if month <= 12 && day > 12 =>
        _parts(Some(m.group(3)), month.toString, day.toString)
      case _ => None
    }
  }

  private def _english_parts(m: Regex.Match): Option[DateParts] =
    _month(m.group(1)).flatMap(month => _parts(Some(m.group(3)), month.toString, m.group(2)))

  private def _english_yearless_parts(m: Regex.Match): Option[DateParts] =
    _month(m.group(1)).flatMap(month => _parts(None, month.toString, m.group(2)))

  private def _english_day_first_parts(m: Regex.Match): Option[DateParts] =
    _month(m.group(2)).flatMap(month => _parts(Some(m.group(3)), month.toString, m.group(1)))

  private def _english_day_first_yearless_parts(
      m: Regex.Match
  ): Option[DateParts] =
    _month(m.group(2)).flatMap(month => _parts(None, month.toString, m.group(1)))

  private def _japanese_range_parts(
      m: Regex.Match
  ): Option[(DateParts, DateParts)] =
    for {
      start <- _parts(Some(m.group(1)), m.group(2), m.group(3))
      end <- _parts(Option(m.group(4)), m.group(5), m.group(6))
    } yield start -> end

  private def _japanese_yearless_range_parts(
      m: Regex.Match
  ): Option[(DateParts, DateParts)] =
    for {
      start <- _parts(None, m.group(1), m.group(2))
      end <- _parts(None, m.group(3), m.group(4))
    } yield start -> end

  private def _numeric_range_parts(
      m: Regex.Match
  ): Option[(DateParts, DateParts)] =
    for {
      start <- _parts(Some(m.group(1)), m.group(2), m.group(3))
      end <- _parts(Option(m.group(4)), m.group(5), m.group(6))
    } yield start -> end

  private def _english_range_parts(
      m: Regex.Match
  ): Option[(DateParts, DateParts)] =
    for {
      startmonth <- _month(m.group(1))
      endmonth <- _month(m.group(4))
      start <- _parts(Some(m.group(3)), startmonth.toString, m.group(2))
      end <- _parts(Option(m.group(6)), endmonth.toString, m.group(5))
    } yield start -> end

  private def _english_day_first_range_parts(
      m: Regex.Match
  ): Option[(DateParts, DateParts)] =
    for {
      startmonth <- _month(m.group(2))
      endmonth <- _month(m.group(5))
      start <- _parts(Some(m.group(3)), startmonth.toString, m.group(1))
      end <- _parts(Option(m.group(6)), endmonth.toString, m.group(4))
    } yield start -> end

  private def _english_end_year_range_parts(
      m: Regex.Match
  ): Option[(DateParts, DateParts)] =
    for {
      startmonth <- _month(m.group(1))
      endmonth <- _month(m.group(3))
      start <- _parts(None, startmonth.toString, m.group(2))
      end <- _parts(Some(m.group(5)), endmonth.toString, m.group(4))
    } yield start -> end

  private def _japanese_datetime_parts(m: Regex.Match): Option[LocalDateTime] =
    _localized_hour(m.group(5), Option(m.group(4))).flatMap(hour =>
      _datetime_parts(
        m.group(1),
        m.group(2),
        m.group(3),
        hour.toString,
        m.group(6),
        Option(m.group(7)).getOrElse("0")
      )
    )

  private def _numeric_datetime_parts(m: Regex.Match): Option[LocalDateTime] =
    _datetime_parts(
      m.group(1),
      m.group(2),
      m.group(3),
      m.group(4),
      m.group(5),
      Option(m.group(6)).getOrElse("0")
    )

  private def _english_datetime_parts(m: Regex.Match): Option[LocalDateTime] =
    _month(m.group(1)).flatMap { month =>
      val hour = _localized_hour(m.group(4), Option(m.group(7)))
      hour.flatMap(value =>
        _datetime_parts(
          m.group(3),
          month.toString,
          m.group(2),
          value.toString,
          m.group(5),
          Option(m.group(6)).getOrElse("0")
        )
      )
    }

  private def _english_day_first_datetime_parts(
      m: Regex.Match
  ): Option[LocalDateTime] =
    _month(m.group(2)).flatMap { month =>
      _localized_hour(m.group(4), Option(m.group(7))).flatMap(hour =>
        _datetime_parts(
          m.group(3),
          month.toString,
          m.group(1),
          hour.toString,
          m.group(5),
          Option(m.group(6)).getOrElse("0")
        )
      )
    }

  private def _parts(
      year: Option[String],
      month: String,
      day: String
  ): Option[DateParts] =
    for {
      parsedyear <- year match {
        case Some(value) => value.toIntOption.map(Some(_))
        case None => Some(None)
      }
      parsedmonth <- month.toIntOption
      parsedday <- day.toIntOption
    } yield DateParts(parsedyear, parsedmonth, parsedday)

  private def _resolve_date(
      parts: DateParts,
      context: Context
  ): Option[LocalDate] =
    parts.year match {
      case Some(year) => _date(year, parts.month, parts.day)
      case None =>
        _date(context.referenceDate.getYear, parts.month, parts.day).flatMap { date =>
          if (date.isBefore(context.referenceDate))
            _date(context.referenceDate.getYear + 1, parts.month, parts.day)
          else
            Some(date)
        }
    }

  private def _resolve_range(
      startparts: DateParts,
      endparts: DateParts,
      context: Context
  ): Option[DateRange] = {
    val years = (startparts.year, endparts.year) match {
      case (Some(startyear), Some(endyear)) => Some(startyear -> endyear)
      case (Some(startyear), None) =>
        Some(startyear -> (startyear + _crosses_year(startparts, endparts)))
      case (None, Some(endyear)) =>
        Some((endyear - _crosses_year(startparts, endparts)) -> endyear)
      case (None, None) =>
        val startyear = context.referenceDate.getYear
        Some(startyear -> (startyear + _crosses_year(startparts, endparts)))
    }
    years.flatMap { case (startyear, endyear) =>
      for {
        initialstart <- _date(startyear, startparts.month, startparts.day)
        initialend <- _date(endyear, endparts.month, endparts.day)
        shifted =
          if (startparts.year.isEmpty && endparts.year.isEmpty && initialend.isBefore(context.referenceDate))
            (initialstart.plusYears(1), initialend.plusYears(1))
          else
            (initialstart, initialend)
        if !shifted._2.isBefore(shifted._1)
      } yield DateRange(shifted._1, shifted._2)
    }
  }

  private def _crosses_year(start: DateParts, end: DateParts): Int =
    if (end.month < start.month || (end.month == start.month && end.day < start.day))
      1
    else
      0

  private def _date(year: Int, month: Int, day: Int): Option[LocalDate] =
    Try(LocalDate.of(year, month, day)).toOption

  private def _datetime_parts(
      year: String,
      month: String,
      day: String,
      hour: String,
      minute: String,
      second: String
  ): Option[LocalDateTime] =
    for {
      parsedyear <- year.toIntOption
      parsedmonth <- month.toIntOption
      parsedday <- day.toIntOption
      parsedhour <- hour.toIntOption
      parsedminute <- minute.toIntOption
      parsedsecond <- second.toIntOption
      datetime <- Try(
        LocalDateTime.of(
          parsedyear,
          parsedmonth,
          parsedday,
          parsedhour,
          parsedminute,
          parsedsecond
        )
      ).toOption
    } yield datetime

  private def _ampm_hour(hour: Int, marker: String): Option[Int] =
    if (hour < 1 || hour > 12)
      None
    else
      marker.toLowerCase(Locale.ROOT) match {
        case "am" => Some(if (hour == 12) 0 else hour)
        case "pm" => Some(if (hour == 12) 12 else hour + 12)
        case _ => None
      }

  private def _localized_hour(
      rawhour: String,
      marker: Option[String]
  ): Option[Int] =
    rawhour.toIntOption.flatMap { hour =>
      marker.map(_.toLowerCase(Locale.ROOT)) match {
        case Some("am" | "午前") => _ampm_hour(hour, "am")
        case Some("pm" | "午後") => _ampm_hour(hour, "pm")
        case Some(_) => None
        case None if hour >= 0 && hour <= 23 => Some(hour)
        case None => None
      }
    }

  private def _western_year(era: String, year: Int): Option[Int] =
    if (year < 1)
      None
    else
      era match {
        case "令和" => Some(2018 + year)
        case "平成" => Some(1988 + year)
        case "昭和" => Some(1925 + year)
        case _ => None
      }

  private def _month(value: String): Option[Int] =
    _months.get(value.toLowerCase(Locale.ROOT))
}
