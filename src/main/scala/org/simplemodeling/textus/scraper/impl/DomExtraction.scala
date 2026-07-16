/*
 * @since   Jul. 13, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import java.net.{IDN, URI}
import java.time.{LocalDate, ZoneId}
import java.time.format.DateTimeFormatter
import java.util.Locale
import scala.jdk.CollectionConverters.*
import scala.util.Try
import cats.syntax.all.*
import io.circe.Json
import io.circe.parser.parse
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.i18n.{
  TextNormalizationRequest,
  TextNormalizationResult,
  TextNormalizer
}
import org.goldenport.record.Record
import org.jsoup.Jsoup
import org.jsoup.nodes.{Document, Element}
import org.simplemodeling.textus.scraper.datatype.*
import org.simplemodeling.textus.scraper.value.{
  DomProjection,
  DomProjectionSource,
  ExtractRecordsRequest,
  ExtractRecordsResult,
  ExtractionFieldRule,
  ExtractionRule,
  FieldMergePolicy,
  FieldSourceKind,
  FieldSourceRule,
  LinkedDetailRule,
  NormalizationRule,
  RecordFilterRule,
  RecordSelectorPolicy,
  ScrapeDiagnostic,
  SelectDomElementsRequest,
  SelectDomElementsResult
}

private[scraper] object DomExtraction {
  type NamedRuleResolver =
    (String, Option[String]) => Consequence[ExtractionRule]

  private val _default_limit = 100
  private val _maximum_limit = 1000
  private val _context_keys = Set("locale", "timezone", "reference_date")

  private def _diagnostic(
      kind: String,
      message: String,
      fieldname: Option[String] = None,
      selector: Option[String] = None,
      sourceurl: Option[String] = None,
      recordindex: Option[Int] = None
  ): ScrapeDiagnostic =
    ScrapeDiagnostic(
      ScrapeErrorKind(kind),
      ScrapeErrorMessage(message),
      fieldname.map(ScrapedFieldName.apply),
      selector.map(CssSelector.apply),
      sourceurl.map(ScrapeUrl.apply),
      recordindex
    )

  private final case class ExtractRecordsContext(
      locale: Option[Locale],
      timezone: Option[ZoneId],
      referencedate: Option[LocalDate]
  )

  private object ExtractRecordsContext {
    val empty = ExtractRecordsContext(None, None, None)
  }

  def selectDomElements(
      request: SelectDomElementsRequest
  ): Consequence[SelectDomElementsResult] =
    _document(request.body.value, request.base_url.map(_.value)).flatMap { document =>
      _select(document, request.selector.value).flatMap { selected =>
        val windowed = _window(selected, request.offset, request.limit)
        windowed
          .traverse(element =>
            _project_element(document, element, request.base_url.map(_.value), request.projections)
          )
          .map { elements =>
            val diagnostics =
              if (selected.isEmpty)
                Vector(
                  _diagnostic(
                    "no_match",
                    s"Selector matched no elements: ${request.selector}",
                    None,
                    Some(request.selector.value),
                    None,
                    None
                  )
                )
              else
                Vector.empty
            val limitdiagnostics = _limit_diagnostics(
              selected.size,
              request.offset,
              request.limit,
              Some(request.selector.value)
            )
            SelectDomElementsResult(elements, diagnostics ++ limitdiagnostics)
          }
      }
    }

  def extractRecords(
      request: ExtractRecordsRequest,
      linkedloader: Option[String => StaticSourceLoader.Result] = None,
      namedruleresolver: NamedRuleResolver = _unavailable_named_rule
  )(using ExecutionContext): Consequence[ExtractRecordsResult] =
    _extract_records_context(request.context).flatMap { extractioncontext =>
      given ExtractRecordsContext = extractioncontext
      _resolve_rule(request, namedruleresolver).flatMap { rule =>
        _validate_baseline_request(request, rule).flatMap { _ =>
          _document(request.body.value, request.base_url.map(_.value)).flatMap { document =>
            _record_elements(
              document,
              rule.record_selectors.map(_.value),
              rule.selector_policy
            ).flatMap { elements =>
              elements
                .zipWithIndex
                .traverse { case (element, sourceindex) =>
                  _extract_record(
                    document,
                    element,
                    request.base_url.map(_.value),
                    rule.fields,
                    sourceindex
                  )
                }
                .flatMap(
                  _apply_linked_details(
                    _,
                    request.base_url.map(_.value),
                    rule.linked_detail,
                    linkedloader
                  )
                )
                .flatMap(_apply_filters(_, rule.filters))
                .map { filtered =>
                  val diagnostics = filtered.flatMap(_.diagnostics) ++
                    (if (elements.isEmpty)
                       Vector(
                         _diagnostic(
                           "no_match",
                           "Extraction rule matched no record elements",
                           None,
                           None,
                           None,
                           None
                         )
                       )
                     else
                       Vector.empty)
                  val accepted = filtered.filter(_.record.nonEmpty)
                  val rejectedprovenance = filtered
                    .filter(_.record.isEmpty)
                    .flatMap { extracted =>
                      val rejectionkinds =
                        extracted.diagnostics.map(_.kind).distinct
                      extracted.provenance.map(
                        _.toRejectedRecord(
                          extracted.sourceindex,
                          rejectionkinds.map(_.value)
                        )
                      )
                    }
                  val deduplicated = _deduplicate(
                    accepted,
                    rule.deduplicate_fields.map(_.value)
                  )
                  val selected =
                    _window(deduplicated, request.offset, request.limit)
                  val limitdiagnostics = _limit_diagnostics(
                    deduplicated.size,
                    request.offset,
                    request.limit,
                    None
                  )
                  ExtractRecordsResult(
                    selected.flatMap(_.record),
                    diagnostics ++ limitdiagnostics,
                    selected.zipWithIndex.flatMap { case (extracted, index) =>
                      extracted.provenance.map(_.toRecord(index))
                    },
                    rejectedprovenance,
                    rule.name,
                    rule.version
                  )
                }
            }
          }
        }
      }
    }

  private def _project_element(
      document: Document,
      element: Element,
      baseurl: Option[String],
      projections: Vector[DomProjection]
  ): Consequence[Record] =
    projections
      .foldLeft(Consequence.success(Vector.empty[(String, Any)])) {
        (result, projection) =>
          result.flatMap { fields =>
            _projection_value(document, element, baseurl, projection).map {
              case Some(value) => fields :+ (projection.field_name.value -> value)
              case None        => fields
            }
          }
      }
      .map(fields => Record.dataAuto(fields*))

  private def _resolve_rule(
      request: ExtractRecordsRequest,
      namedruleresolver: NamedRuleResolver
  ): Consequence[org.simplemodeling.textus.scraper.value.ExtractionRule] =
    (request.inline_rule, request.rule_name) match {
      case (Some(_), Some(_)) =>
        Consequence.resourceInvalid(
          "ExtractRecords accepts either inline_rule or rule_name, not both"
        )
      case (Some(rule), None) =>
        Consequence.success(rule)
      case (None, Some(name)) =>
        namedruleresolver(name.value, request.rule_version.map(_.value))
      case (None, None) =>
        Consequence.resourceInvalid(
          "ExtractRecords requires inline_rule or rule_name"
        )
    }

  private def _unavailable_named_rule(
      name: String,
      version: Option[String]
  ): Consequence[ExtractionRule] = {
    val requested = version.map(x => s" version $x").getOrElse("")
    Consequence.resourceInvalid(
      s"Named extraction rule resolver is unavailable: $name$requested"
    )
  }

  private def _extract_records_context(
      context: Option[Record]
  ): Consequence[ExtractRecordsContext] =
    context match {
      case None => Consequence.success(ExtractRecordsContext.empty)
      case Some(record) =>
        val unknownkeys = record.keySet -- _context_keys
        if (unknownkeys.nonEmpty)
          Consequence.resourceInvalid(
            s"ExtractRecords context contains unsupported keys: ${unknownkeys.toVector.sorted.mkString(", ")}"
          )
        else
          for {
            locale <- record.getString("locale").traverse(_context_locale)
            timezone <- record.getString("timezone").traverse(_context_timezone)
            referencedate <- record
              .getString("reference_date")
              .traverse(_context_reference_date)
          } yield ExtractRecordsContext(locale, timezone, referencedate)
    }

  private def _context_locale(value: String): Consequence[Locale] = {
    val tag = value.trim.replace('_', '-')
    val locale = Locale.forLanguageTag(tag)
    if (tag.nonEmpty && locale.getLanguage.nonEmpty)
      Consequence.success(locale)
    else
      Consequence.resourceInvalid(
        s"ExtractRecords context locale is invalid: $value"
      )
  }

  private def _context_timezone(value: String): Consequence[ZoneId] =
    Try(ZoneId.of(value.trim)).toOption match {
      case Some(timezone) => Consequence.success(timezone)
      case None =>
        Consequence.resourceInvalid(
          s"ExtractRecords context timezone is invalid: $value"
        )
    }

  private def _context_reference_date(value: String): Consequence[LocalDate] = {
    _iso_date(value) match {
      case Some(referencedate) => Consequence.success(referencedate)
      case None =>
        Consequence.resourceInvalid(
          s"ExtractRecords context reference_date is invalid: $value"
        )
    }
  }

  private def _validate_baseline_request(
      request: ExtractRecordsRequest,
      rule: ExtractionRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Unit] =
    if (request.inline_rule.nonEmpty && request.rule_version.nonEmpty)
      Consequence.resourceInvalid(
        "ExtractRecords rule_version applies only to named rules"
      )
    else
      _validate_field_sources(rule.fields.flatMap(_.candidates)) *>
        _validate_normalizers(rule.fields.flatMap(_.normalizers)) *>
        _validate_filters(rule.filters) *>
        rule.linked_detail.traverse_(_validate_linked_detail(request, _))

  private def _validate_linked_detail(
      request: ExtractRecordsRequest,
      rule: LinkedDetailRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Unit] = {
    val maxpages = rule.max_pages.getOrElse(8)
    if (request.base_url.isEmpty)
      Consequence.resourceInvalid(
        "ExtractRecords base_url is required for linked_detail"
      )
    else if (rule.link_field.value.trim.isEmpty)
      Consequence.resourceInvalid(
        "LinkedDetailRule.link_field must not be empty"
      )
    else if (rule.record_selectors.isEmpty)
      Consequence.resourceInvalid(
        "LinkedDetailRule.record_selectors must not be empty"
      )
    else if (rule.fields.isEmpty)
      Consequence.resourceInvalid(
        "LinkedDetailRule.fields must not be empty"
      )
    else if (maxpages < 1 || maxpages > 8)
      Consequence.resourceInvalid(
        "LinkedDetailRule.max_pages must be between 1 and 8"
      )
    else if (rule.allowed_path_prefixes.exists(x => !_valid_path_prefix(x.value)))
      Consequence.resourceInvalid(
        "LinkedDetailRule.allowed_path_prefixes must be absolute paths without query or fragment"
      )
    else
      _validate_field_sources(rule.fields.flatMap(_.candidates)) *>
        _validate_normalizers(rule.fields.flatMap(_.normalizers)) *>
        _validate_filters(rule.filters)
  }

  private def _validate_field_sources(
      sources: Vector[FieldSourceRule]
  ): Consequence[Unit] =
    sources.traverse_(_validate_field_source)

  private def _validate_field_source(
      source: FieldSourceRule
  ): Consequence[Unit] = {
    val allowed = source.source match {
      case FieldSourceKind.following_siblings_text =>
        Set("stop_selector", "max_elements", "max_chars")
      case FieldSourceKind.json_ld_text =>
        Set("path", "schema_type", "max_elements", "max_chars")
      case FieldSourceKind.resolved_urls =>
        Set("max_elements")
      case _ => Set.empty[String]
    }
    val invalid = source.parameters.filterNot(x => allowed.contains(x.name.value))
    if (invalid.nonEmpty)
      Consequence.resourceInvalid(
        s"${source.source.value} does not accept field source parameters: ${invalid.map(_.name.value).distinct.sorted.mkString(", ")}"
      )
    else
      for {
        _ <- _optional_single_parameter(source, "stop_selector").map(_ => ())
        _ <- _optional_single_parameter(source, "path").map(_ => ())
        _ <- _optional_single_parameter(source, "schema_type").map(_ => ())
        _ <- _optional_positive_int_parameter(source, "max_elements").map(_ => ())
        _ <- _optional_positive_int_parameter(source, "max_chars").map(_ => ())
      } yield ()
  }

  private def _optional_single_parameter(
      source: FieldSourceRule,
      name: String
  ): Consequence[Option[String]] = {
    val values = source.parameters.filter(_.name.value == name).map(_.value.value)
    if (values.size <= 1)
      Consequence.success(values.headOption.map(_.trim).filter(_.nonEmpty))
    else
      Consequence.resourceInvalid(
        s"${source.source.value} accepts at most one $name parameter"
      )
  }

  private def _optional_positive_int_parameter(
      source: FieldSourceRule,
      name: String
  ): Consequence[Option[Int]] =
    _optional_single_parameter(source, name).flatMap {
      case None => Consequence.success(None)
      case Some(value) =>
        value.toIntOption.filter(_ > 0) match {
          case Some(number) => Consequence.success(Some(number))
          case None =>
            Consequence.resourceInvalid(
              s"${source.source.value} $name must be a positive integer"
            )
        }
    }

  private def _validate_normalizers(
      normalizers: Vector[NormalizationRule]
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Unit] =
    normalizers.traverse_(_validate_normalizer)

  private def _validate_normalizer(
      normalizer: NormalizationRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Unit] =
    _normalization_kind(normalizer) match {
      case "remove_stop_words" => _stop_word_values(normalizer).map(_ => ())
      case "replace_literal" => _literal_replacement(normalizer).map(_ => ())
      case "alias_map" => _alias_map(normalizer).map(_ => ())
      case kind @ ("remove_prefixes" | "remove_suffixes") =>
        _edge_values(normalizer, kind).map(_ => ())
      case kind @ ("lowercase" | "uppercase")
          if normalizer.parameters.isEmpty =>
        Consequence.unit
      case kind @ ("lowercase" | "uppercase") =>
        Consequence.resourceInvalid(s"$kind does not accept parameters")
      case "parse_iso_date" if normalizer.parameters.isEmpty => Consequence.unit
      case "parse_iso_date" =>
        Consequence.resourceInvalid("parse_iso_date does not accept parameters")
      case kind @ ("parse_date" | "parse_datetime" | "parse_date_range_start" |
          "parse_date_range_end" | "parse_date_or_range_start" |
          "parse_date_or_range_end" | "remove_date_range") if normalizer.parameters.isEmpty =>
        Consequence.unit
      case kind @ ("parse_date" | "parse_datetime" | "parse_date_range_start" |
          "parse_date_range_end" | "parse_date_or_range_start" |
          "parse_date_or_range_end" | "remove_date_range") =>
        Consequence.resourceInvalid(s"$kind does not accept parameters")
      case "empty_to_null" if normalizer.parameters.isEmpty => Consequence.unit
      case "empty_to_null" =>
        Consequence.resourceInvalid("empty_to_null does not accept parameters")
      case other =>
        Consequence.resourceInvalid(s"Unsupported normalization kind: $other")
    }

  private def _validate_filters(
      filters: Vector[RecordFilterRule]
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Unit] =
    filters.traverse_(_validate_filter)

  private def _validate_filter(
      filter: RecordFilterRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Unit] =
    _filter_kind(filter) match {
      case kind @ (
            "exclude_exact" | "exclude_prefix" | "exclude_contains" | "include_prefix"
          ) =>
        (_filter_field_name(filter), filter.value) match {
          case (Some(_), Some(_)) =>
            _canonical_filter_values(filter).flatMap { values =>
              if (values.forall(_.nonEmpty)) Consequence.unit
              else
                Consequence.resourceInvalid(
                  s"$kind requires a non-empty canonical value"
                )
            }
          case _ =>
            Consequence.resourceInvalid(
              s"$kind requires non-empty field_name and value"
            )
        }
      case kind @ ("include_url_host" | "exclude_url_host") =>
        (_filter_field_name(filter), filter.value) match {
          case (Some(_), Some(_)) => _canonical_filter_hosts(filter).map(_ => ())
          case _ =>
            Consequence.resourceInvalid(
              s"$kind requires non-empty field_name and value"
            )
        }
      case kind @ ("include_url_path_prefix" | "exclude_url_path_prefix") =>
        (_filter_field_name(filter), filter.value) match {
          case (Some(_), Some(_)) =>
            _canonical_filter_path_prefixes(filter).map(_ => ())
          case _ =>
            Consequence.resourceInvalid(
              s"$kind requires non-empty field_name and value"
            )
        }
      case "include_length" =>
        _filter_field_name(filter) match {
          case Some(_) if filter.value.isEmpty => _length_bounds(filter).map(_ => ())
          case Some(_) =>
            Consequence.resourceInvalid(
              "include_length accepts min and max parameters instead of value"
            )
          case None =>
            Consequence.resourceInvalid(
              "include_length requires non-empty field_name"
            )
        }
      case other =>
        Consequence.resourceInvalid(s"Unsupported record filter kind: $other")
    }

  private def _document(
      body: String,
      baseurl: Option[String]
  ): Consequence[Document] =
    try {
      Consequence.success(Jsoup.parse(body, baseurl.getOrElse("")))
    } catch {
      case e: IllegalArgumentException =>
        Consequence.resourceInvalid(e.getMessage)
    }

  private def _select(
      element: Element,
      selector: String
  ): Consequence[Vector[Element]] =
    try {
      Consequence.success(element.select(selector).asScala.toVector)
    } catch {
      case e: org.jsoup.select.Selector.SelectorParseException =>
        Consequence.resourceInvalid(
          s"Invalid CSS selector '$selector': ${e.getMessage}"
        )
      case e: IllegalArgumentException =>
        Consequence.resourceInvalid(
          s"Invalid CSS selector '$selector': ${e.getMessage}"
        )
    }

  private def _record_elements(
      document: Document,
      selectors: Vector[String],
      policy: RecordSelectorPolicy
  ): Consequence[Vector[Element]] =
    if (selectors.isEmpty)
      Consequence.resourceInvalid(
        "ExtractionRule.record_selectors must not be empty"
      )
    else
      policy match {
        case RecordSelectorPolicy.first_non_empty =>
          selectors.foldLeft(Consequence.success(Vector.empty[Element])) {
            (result, selector) =>
              result.flatMap { current =>
                if (current.nonEmpty) Consequence.success(current)
                else _select(document, selector)
              }
          }
        case RecordSelectorPolicy.union =>
          selectors.foldLeft(Consequence.success(Vector.empty[Element])) {
            (result, selector) =>
              result.flatMap(current =>
                _select(document, selector).map(xs => (current ++ xs).distinct)
              )
          }
        case _ =>
          Consequence.resourceInvalid(
            s"Unsupported record selector policy: ${policy.value}"
          )
      }

  private final case class ExtractedRecord(
      record: Option[Record],
      sourceindex: Int,
      provenance: Vector[FieldProvenance],
      diagnostics: Vector[ScrapeDiagnostic]
  )

  private final case class SelectedFieldValue(
      rawvalue: Any,
      value: Any,
      source: FieldSourceRule,
      i18nprofile: Option[String],
      locale: Option[Locale],
      i18ntransforms: Vector[String]
  )

  private final case class DisplayNormalization(
      value: Any,
      profile: Option[String],
      locale: Option[Locale],
      transforms: Vector[String]
  )

  private final case class FieldProvenance(
      fieldname: String,
      selected: SelectedFieldValue,
      normalizedvalue: Option[Any],
      normalizers: Vector[NormalizationRule],
      origin: String = "parent",
      sourceurl: Option[String] = None
  ) {
    def toRecord(recordindex: Int): Record =
      _to_record(Vector("record_index" -> recordindex))

    def toRejectedRecord(
        sourceindex: Int,
        rejectionkinds: Vector[String]
    ): Record =
      _to_record(
        Vector(
          "source_record_index" -> sourceindex,
          "rejection_kinds" -> rejectionkinds
        )
      )

    private def _to_record(identityfields: Vector[(String, Any)]): Record = {
      val source = selected.source
      val fields = identityfields ++ Vector[(String, Any)](
        "field_name" -> fieldname,
        "source_kind" -> source.source.value,
        "raw_value" -> selected.rawvalue,
        "origin" -> origin,
        "normalizers" -> normalizers.map(x => _normalization_kind(x))
      ) ++
        normalizedvalue.toVector.map("normalized_value" -> _) ++
        source.selector.toVector.map(x => "selector" -> x.value) ++
        source.attribute_name.toVector.map(x => "attribute_name" -> x.value) ++
        source.reference_field.toVector.map(x => "reference_field" -> x.value) ++
        sourceurl.toVector.map("source_url" -> _) ++
        selected.i18nprofile.toVector.map("i18n_profile" -> _) ++
        selected.locale.toVector.map(x => "locale" -> x.toLanguageTag) ++
        Option
          .when(selected.i18ntransforms.nonEmpty)(
            "i18n_transforms" -> selected.i18ntransforms
          )
          .toVector
      Record.dataAuto(fields*)
    }
  }

  private final case class LinkedDetailPage(
      details: Vector[ExtractedRecord],
      diagnostics: Vector[ScrapeDiagnostic]
  )

  private final case class LinkedDetailState(
      records: Vector[ExtractedRecord],
      pages: Map[String, LinkedDetailPage],
      attempted: Int
  )

  private def _apply_linked_details(
      records: Vector[ExtractedRecord],
      baseurl: Option[String],
      rule: Option[LinkedDetailRule],
      loader: Option[String => StaticSourceLoader.Result]
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Vector[ExtractedRecord]] =
    rule match {
      case None => Consequence.success(records)
      case Some(detailrule) =>
        loader match {
          case None =>
            Consequence.serviceUnavailable(
            "ExtractRecords linked_detail requires a static source loader"
          )
          case Some(load) =>
            val sourcebase = baseurl.get
            val maxpages = detailrule.max_pages.getOrElse(8)
            records
              .foldLeft(
                Consequence.success(
                  LinkedDetailState(Vector.empty, Map.empty, 0)
                )
              ) { (result, parent) =>
                result.flatMap { state =>
                  parent.record match {
                case None =>
                  Consequence.success(
                    state.copy(records = state.records :+ parent)
                  )
                case Some(parentrecord) =>
                  _linked_detail_url(
                    sourcebase,
                    parentrecord,
                    detailrule
                  ) match {
                    case Left(diagnostic) =>
                      val indexed = diagnostic.copy(
                        record_index = Some(parent.sourceindex)
                      )
                      Consequence.success(
                        state.copy(
                          records = state.records :+ parent.copy(
                            diagnostics = parent.diagnostics :+ indexed
                          )
                        )
                      )
                    case Right(url) =>
                      state.pages.get(url) match {
                        case Some(page) =>
                          Consequence.success(
                            state.copy(
                              records = state.records ++
                                _merge_linked_detail(parent, page, detailrule, url)
                            )
                          )
                        case None if state.attempted >= maxpages =>
                          val diagnostic = _linked_diagnostic(
                            "limit_reached",
                            s"Linked detail page limit reached: $maxpages",
                            detailrule.link_field.value,
                            url,
                            parent.sourceindex
                          )
                          Consequence.success(
                            state.copy(
                              records = state.records :+ parent.copy(
                                diagnostics = parent.diagnostics :+ diagnostic
                              )
                            )
                          )
                        case None =>
                          _load_linked_detail(load, url, detailrule).map { page =>
                            state.copy(
                              records = state.records ++
                                _merge_linked_detail(parent, page, detailrule, url),
                              pages = state.pages.updated(url, page),
                              attempted = state.attempted + 1
                            )
                          }
                      }
                  }
                  }
                }
              }
              .map(_.records)
        }
    }

  private def _linked_detail_url(
      baseurl: String,
      record: Record,
      rule: LinkedDetailRule
  ): Either[ScrapeDiagnostic, String] =
    _filter_values(record, rule.link_field.value).headOption match {
      case None =>
        Left(
          _diagnostic(
            "field_missing",
            s"Linked detail field has no value: ${rule.link_field}",
            Some(rule.link_field.value),
            None,
            None,
            None
          )
        )
      case Some(candidate) =>
        _same_origin_url(baseurl, candidate, rule.allowed_path_prefixes.map(_.value))
          .leftMap { message =>
            _diagnostic(
              "source_error",
              message,
              Some(rule.link_field.value),
              None,
              None,
              None
            )
          }
    }

  private def _same_origin_url(
      baseurl: String,
      candidate: String,
      allowedpaths: Vector[String]
  ): Either[String, String] =
    try {
      val base = URI.create(baseurl)
      val resolved = base.resolve(candidate)
      val scheme = Option(resolved.getScheme).map(_.toLowerCase(Locale.ROOT))
      val sameorigin =
        scheme.exists(x => x == "http" || x == "https") &&
          scheme == Option(base.getScheme).map(_.toLowerCase(Locale.ROOT)) &&
          Option(resolved.getHost).map(_.toLowerCase(Locale.ROOT)) ==
            Option(base.getHost).map(_.toLowerCase(Locale.ROOT)) &&
          _effective_port(resolved) == _effective_port(base)
      val path = Option(resolved.getRawPath).filter(_.nonEmpty).getOrElse("/")
      val allowed = allowedpaths.isEmpty || allowedpaths.exists(path.startsWith)
      if (!sameorigin)
        Left("Linked detail URL must use the base URL origin")
      else if (!allowed)
        Left("Linked detail URL path is outside the configured prefixes")
      else
        Right(resolved.toString)
    } catch {
      case _: IllegalArgumentException => Left("Linked detail URL is invalid")
    }

  private def _effective_port(uri: URI): Int =
    if (uri.getPort >= 0) uri.getPort
    else if (Option(uri.getScheme).exists(_.equalsIgnoreCase("https"))) 443
    else 80

  private def _load_linked_detail(
      loader: String => StaticSourceLoader.Result,
      url: String,
      rule: LinkedDetailRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[LinkedDetailPage] =
    loader(url) match {
      case StaticSourceLoader.Failed(kind, message) =>
        Consequence.success(
          LinkedDetailPage(
            Vector.empty,
            Vector(
              _diagnostic(
                kind.name,
                _bounded_diagnostic_message(message),
                Some(rule.link_field.value),
                None,
                Some(url),
                None
              )
            )
          )
        )
      case StaticSourceLoader.Loaded(_, status, _) if status < 200 || status >= 300 =>
        Consequence.success(
          LinkedDetailPage(
            Vector.empty,
            Vector(
              _diagnostic(
                "source_error",
                s"Linked detail source returned HTTP $status",
                Some(rule.link_field.value),
                None,
                Some(url),
                None
              )
            )
          )
        )
      case StaticSourceLoader.Loaded(_, _, body) =>
        _document(body, Some(url)).flatMap { document =>
          _record_elements(
            document,
            rule.record_selectors.map(_.value),
            rule.selector_policy
          ).flatMap { elements =>
            elements.zipWithIndex
              .traverse { case (element, sourceindex) =>
                _extract_record(
                  document,
                  element,
                  Some(url),
                  rule.fields,
                  sourceindex
                )
              }
              .flatMap(_apply_filters(_, rule.filters))
              .map { extracted =>
                val accepteddetails = extracted.filter(_.record.nonEmpty).map { detail =>
                  detail.copy(
                    provenance = detail.provenance.map(
                      _.copy(origin = "linked_detail", sourceurl = Some(url))
                    )
                  )
                }
                val diagnostics = extracted.flatMap(_.diagnostics)
                if (accepteddetails.nonEmpty)
                  LinkedDetailPage(accepteddetails, diagnostics)
                else
                  LinkedDetailPage(
                    Vector.empty,
                    diagnostics :+ _diagnostic(
                      "parse_error",
                      "Linked detail page produced no accepted records",
                      Some(rule.link_field.value),
                      Some(rule.record_selectors.map(_.value).mkString(",")),
                      Some(url),
                      None
                    )
                  )
              }
          }
        }
    }

  private def _merge_linked_detail(
      parent: ExtractedRecord,
      page: LinkedDetailPage,
      rule: LinkedDetailRule,
      url: String
  ): Vector[ExtractedRecord] = {
    val diagnostics = page.diagnostics.map(
      _.copy(source_url = Some(ScrapeUrl(url)), record_index = Some(parent.sourceindex))
    )
    parent.record match {
      case Some(parentrecord) if page.details.nonEmpty =>
        page.details.flatMap { detail =>
          detail.record.map { detailrecord =>
            val (record, provenance) =
              if (rule.merge_policy == FieldMergePolicy.detail_overrides) {
                val detailkeys = detailrecord.keySet
                (
                  _overlay_record(parentrecord, detailrecord),
                  parent.provenance.filterNot(x => detailkeys.contains(x.fieldname)) ++
                    detail.provenance
                )
              } else {
                val parentkeys = parentrecord.keySet
                (
                  _overlay_record(detailrecord, parentrecord),
                  detail.provenance.filterNot(x => parentkeys.contains(x.fieldname)) ++
                    parent.provenance
                )
              }
            parent.copy(
              record = Some(record),
              provenance = provenance,
              diagnostics = parent.diagnostics ++ diagnostics
            )
          }
        }
      case _ =>
        Vector(parent.copy(diagnostics = parent.diagnostics ++ diagnostics))
    }
  }

  private def _overlay_record(base: Record, overlay: Record): Record =
    overlay.fields.foldLeft(base) { (result, field) =>
      result.upsertSingle(field.key, field.value.single)
    }

  private def _linked_diagnostic(
      kind: String,
      message: String,
      fieldname: String,
      sourceurl: String,
      recordindex: Int
  ): ScrapeDiagnostic =
    _diagnostic(
      kind,
      message,
      Some(fieldname),
      None,
      Some(sourceurl),
      Some(recordindex)
    )

  private def _bounded_diagnostic_message(message: String): String =
    message.replaceAll("\\s+", " ").trim.take(512)

  private def _valid_path_prefix(value: String): Boolean = {
    val candidate = value.trim
    try {
      val uri = URI.create(candidate)
      candidate.startsWith("/") &&
        Option(uri.getScheme).isEmpty &&
        Option(uri.getRawAuthority).isEmpty &&
        Option(uri.getRawQuery).isEmpty &&
        Option(uri.getRawFragment).isEmpty &&
        Option(uri.getRawPath).contains(candidate)
    } catch {
      case _: IllegalArgumentException => false
    }
  }

  private def _extract_record(
      document: Document,
      element: Element,
      baseurl: Option[String],
      fields: Vector[ExtractionFieldRule],
      sourceindex: Int
  )(using ExecutionContext, ExtractRecordsContext): Consequence[ExtractedRecord] = {
    val initial = (
      Vector.empty[(String, Any)],
      Vector.empty[FieldProvenance],
      Vector.empty[ScrapeDiagnostic],
      false
    )
    fields
      .foldLeft(Consequence.success(initial)) { (result, field) =>
        result.flatMap {
          case (current, currentprovenance, currentdiagnostics, currentrejected) =>
            val currentrecord = Record.dataAuto(current*)
            _first_field_value(
              document,
              element,
              baseurl,
              currentrecord,
              field.candidates
            ).flatMap { selected =>
              _apply_normalizers(selected.map(_.value), field.normalizers)
                .map(value => (selected, value, Option.empty[ScrapeDiagnostic]))
                .recoverWith { conclusion =>
                  Consequence.success((
                    selected,
                    None,
                    Some(_diagnostic(
                      "normalization_error",
                      _bounded_diagnostic_message(conclusion.display),
                      Some(field.name.value),
                      selected.flatMap(_.source.selector).map(_.value),
                      None,
                      None
                    ))
                  ))
                }
            }.map {
              case (selected, Some(value), diagnostic) =>
                val provenance = selected.map(
                  FieldProvenance(field.name.value, _, Some(value), field.normalizers)
                )
                (
                  current :+ (field.name.value -> value),
                  currentprovenance ++ provenance,
                  currentdiagnostics ++ diagnostic,
                  currentrejected
                )
              case (selected, None, normalizationdiagnostic) if field.required.contains(true) =>
                val diagnostic = normalizationdiagnostic.getOrElse(
                  _diagnostic(
                    "field_missing",
                    s"Required field has no value: ${field.name}",
                    Some(field.name.value),
                    None,
                    None,
                    None
                  )
                )
                val provenance = selected.map(
                  FieldProvenance(field.name.value, _, None, field.normalizers)
                )
                (
                  current,
                  currentprovenance ++ provenance,
                  currentdiagnostics :+ diagnostic,
                  true
                )
              case (selected, None, diagnostic) =>
                val provenance = selected.map(
                  FieldProvenance(field.name.value, _, None, field.normalizers)
                )
                (
                  current,
                  currentprovenance ++ provenance,
                  currentdiagnostics ++ diagnostic,
                  currentrejected
                )
            }
        }
      }
      .map { case (values, provenance, diagnostics, rejected) =>
        ExtractedRecord(
          if (rejected) None else Some(Record.dataAuto(values*)),
          sourceindex,
          provenance,
          diagnostics
        )
      }
  }

  private def _first_field_value(
      document: Document,
      element: Element,
      baseurl: Option[String],
      current: Record,
      sources: Vector[FieldSourceRule]
  )(using
      ExecutionContext,
      ExtractRecordsContext
  ): Consequence[Option[SelectedFieldValue]] =
    sources.foldLeft(Consequence.success(Option.empty[SelectedFieldValue])) {
      (result, source) =>
        result.flatMap {
          case value @ Some(_) => Consequence.success(value)
          case None => _field_value(document, element, baseurl, current, source)
        }
    }

  private def _projection_value(
      document: Document,
      element: Element,
      baseurl: Option[String],
      projection: DomProjection
  ): Consequence[Option[Any]] =
    projection.source match {
      case DomProjectionSource.page_title =>
        Consequence.success(
          _bounded_values(
            Vector(document.title()),
            projection.max_elements,
            projection.max_chars
          )
        )
      case DomProjectionSource.following_siblings_text =>
        _following_siblings_text(
          element,
          projection.stop_selector.map(_.value),
          projection.max_elements
        ).map(values =>
          _bounded_values(values, projection.max_elements, projection.max_chars)
        )
      case DomProjectionSource.json_ld_text =>
        val selector =
          projection.selector.map(_.value).getOrElse("script[type=application/ld+json]")
        _targets(document, Some(selector)).map { targets =>
          val values = targets.map(x =>
            Option(x.data()).filter(_.nonEmpty).getOrElse(x.html())
          )
          _bounded_values(values, projection.max_elements, projection.max_chars)
        }
      case source =>
        _targets(element, projection.selector.map(_.value)).map { targets =>
          val values = source match {
            case DomProjectionSource.text     => targets.map(_.text())
            case DomProjectionSource.own_text => targets.map(_.ownText())
            case DomProjectionSource.html     => targets.map(_.html())
            case DomProjectionSource.attribute =>
              _attributes(
                targets,
                projection.attribute_name.map(_.value),
                resolved = false,
                baseurl
              )
            case DomProjectionSource.resolved_url =>
              _attributes(
                targets,
                projection.attribute_name.map(_.value),
                resolved = true,
                baseurl
              )
            case DomProjectionSource.nested_text => targets.map(_.text())
            case DomProjectionSource.nested_attribute =>
              _attributes(
                targets,
                projection.attribute_name.map(_.value),
                resolved = false,
                baseurl
              )
            case _ => Vector.empty
          }
          _bounded_values(
            values,
            projection.max_elements,
            projection.max_chars
          )
        }
    }

  private def _field_value(
      document: Document,
      element: Element,
      baseurl: Option[String],
      current: Record,
      source: FieldSourceRule
  )(using
      ExecutionContext,
      ExtractRecordsContext
  ): Consequence[Option[SelectedFieldValue]] = {
    val rawresult: Consequence[Option[Any]] = source.source match {
      case FieldSourceKind.page_title =>
        Consequence.success(_bounded_values(Vector(document.title()), Some(1), None))
      case FieldSourceKind.constant_value =>
        Consequence.success(_bounded_values(source.constant_value.toVector, Some(1), None))
      case FieldSourceKind.reference_field =>
        Consequence.success(
          _bounded_values(
            source.reference_field.map(_.value).flatMap(current.getAny).toVector,
            Some(1),
            None
          )
        )
      case FieldSourceKind.following_siblings_text =>
        for {
          stopselector <- _optional_single_parameter(source, "stop_selector")
          maxelements <- _optional_positive_int_parameter(source, "max_elements")
          maxchars <- _optional_positive_int_parameter(source, "max_chars")
          values <- _following_siblings_text(element, stopselector, maxelements)
        } yield _bounded_joined_text(values, maxchars)
      case FieldSourceKind.json_ld_text =>
        for {
          path <- _optional_single_parameter(source, "path")
          schematype <- _optional_single_parameter(source, "schema_type")
          maxelements <- _optional_positive_int_parameter(source, "max_elements")
          maxchars <- _optional_positive_int_parameter(source, "max_chars")
          targets <- _targets(
            document,
            source.selector.map(_.value).orElse(Some("script[type=application/ld+json]"))
          )
        } yield {
          val values = targets.flatMap { target =>
            val raw = Option(target.data()).filter(_.nonEmpty).getOrElse(target.html())
            path match {
              case Some(jsonpath) =>
                _json_ld_values(raw, jsonpath, schematype)
              case None =>
                Vector(raw)
            }
          }
          _bounded_values(values, maxelements.orElse(Some(1)), maxchars)
        }
      case FieldSourceKind.resolved_urls =>
        for {
          maxelements <- _optional_positive_int_parameter(source, "max_elements")
          targets <- _targets(element, source.selector.map(_.value))
        } yield _bounded_values(
          _attributes(targets, source.attribute_name.map(_.value), resolved = true, baseurl)
            .filter(_.nonEmpty)
            .distinct,
          maxelements,
          None
        )
      case kind =>
        _targets(element, source.selector.map(_.value)).map { targets =>
          val values = kind match {
            case FieldSourceKind.text     => targets.map(_.text())
            case FieldSourceKind.own_text => targets.map(_.ownText())
            case FieldSourceKind.html     => targets.map(_.html())
            case FieldSourceKind.attribute =>
              _attributes(
                targets,
                source.attribute_name.map(_.value),
                resolved = false,
                baseurl
              )
            case FieldSourceKind.resolved_url =>
              _attributes(
                targets,
                source.attribute_name.map(_.value),
                resolved = true,
                baseurl
              )
            case _ => Vector.empty
          }
          _bounded_values(values, Some(1), None)
        }
    }
    rawresult.flatMap(_.traverse(_selected_field_value(_, source)))
  }

  private def _selected_field_value(
      rawvalue: Any,
      source: FieldSourceRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[SelectedFieldValue] =
    if (_is_display_text_source(source.source))
      _normalize_display_value(rawvalue).map { normalized =>
        SelectedFieldValue(
          rawvalue,
          normalized.value,
          source,
          normalized.profile,
          normalized.locale,
          normalized.transforms
        )
      }
    else
      Consequence.success(
        SelectedFieldValue(rawvalue, rawvalue, source, None, None, Vector.empty)
      )

  private def _is_display_text_source(source: FieldSourceKind): Boolean =
    source match {
      case FieldSourceKind.text | FieldSourceKind.own_text |
          FieldSourceKind.page_title | FieldSourceKind.following_siblings_text |
          FieldSourceKind.constant_value => true
      case _ => false
    }

  private def _normalization_request(
      text: String,
      collectprovenance: Boolean = false
  )(using context: ExtractRecordsContext): TextNormalizationRequest =
    TextNormalizationRequest(
      text,
      locale = context.locale,
      collectProvenance = collectprovenance
    )

  private def _normalize_display_text(
      value: Any
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Any] =
    _normalize_display_value(value).map(_.value)

  private def _normalize_display_value(
      value: Any
  )(using ExecutionContext, ExtractRecordsContext): Consequence[DisplayNormalization] =
    value match {
      case text: String =>
        TextNormalizer
          .normalize(_normalization_request(text, collectprovenance = true))
          .map(_display_normalization)
      case values: Vector[?] =>
        values.traverse(_normalize_display_value).map { normalized =>
          DisplayNormalization(
            normalized.map(_.value),
            normalized.flatMap(_.profile).headOption,
            normalized.flatMap(_.locale).headOption,
            normalized.flatMap(_.transforms).distinct
          )
        }
      case other =>
        Consequence.success(DisplayNormalization(other, None, None, Vector.empty))
    }

  private def _display_normalization(
      result: TextNormalizationResult
  ): DisplayNormalization =
    DisplayNormalization(
      result.text,
      Some(result.profile),
      Some(result.locale),
      result.transforms
    )

  private def _apply_normalizers(
      value: Option[Any],
      normalizers: Vector[NormalizationRule]
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Option[Any]] =
    normalizers.foldLeft(Consequence.success(value)) { (result, normalizer) =>
      result.flatMap {
        case None => Consequence.success(None)
        case Some(text: String) => _apply_normalizer(text, normalizer)
        case Some(other) =>
          Consequence.resourceInvalid(
            s"Normalization '${normalizer.kind}' requires text but received ${other.getClass.getSimpleName}"
          )
      }
    }

  private def _apply_normalizer(
      text: String,
      normalizer: NormalizationRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Option[Any]] = {
    _normalization_kind(normalizer) match {
      case "remove_stop_words" =>
        _stop_word_values(normalizer).flatMap { values =>
          val removed = values.foldLeft(text) { (current, value) =>
            current.replace(value, "")
          }
          TextNormalizer
            .normalize(_normalization_request(removed))
            .map(result => Some(result.text))
        }
      case "replace_literal" =>
        _literal_replacement(normalizer).flatMap { case (from, to) =>
          TextNormalizer
            .normalize(_normalization_request(text.replace(from, to)))
            .map(result => Some(result.text))
        }
      case "alias_map" =>
        _alias_map(normalizer).map { aliases =>
          Some(aliases.find(_._1 == text).fold(text)(_._2))
        }
      case kind @ ("remove_prefixes" | "remove_suffixes") =>
        _edge_values(normalizer, kind)
          .flatMap(_remove_edges(text, _, kind))
          .map(Some(_))
      case "lowercase" =>
        Consequence.success(Some(text.toLowerCase(java.util.Locale.ROOT)))
      case "uppercase" =>
        Consequence.success(Some(text.toUpperCase(java.util.Locale.ROOT)))
      case "parse_iso_date" =>
        _iso_date(text) match {
          case Some(date) => Consequence.success(Some(date.toString))
          case None =>
            Consequence.resourceInvalid(
              "parse_iso_date requires an ISO date or date-time"
            )
        }
      case "parse_date" =>
        FlexibleDateTimeParser
          .parseDate(text, _date_time_context)
          .map(date => Some(date.toString))
      case "parse_datetime" =>
        FlexibleDateTimeParser
          .parseDateTime(text, _date_time_context)
          .map(datetime => Some(datetime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)))
      case "parse_date_range_start" =>
        FlexibleDateTimeParser
          .parseDateRange(text, _date_time_context)
          .map(range => Some(range.start.toString))
      case "parse_date_range_end" =>
        FlexibleDateTimeParser
          .parseDateRange(text, _date_time_context)
          .map(range => Some(range.end.toString))
      case "parse_date_or_range_start" =>
        FlexibleDateTimeParser
          .parseDateOrRangeBoundary(text, _date_time_context, start = true)
          .map(date => Some(date.toString))
      case "parse_date_or_range_end" =>
        FlexibleDateTimeParser
          .parseDateOrRangeBoundary(text, _date_time_context, start = false)
          .map(date => Some(date.toString))
      case "remove_date_range" =>
        FlexibleDateTimeParser
          .removeDateRange(text, _date_time_context)
          .map(Some(_))
      case "empty_to_null" =>
        Consequence.success(Option(text).filter(_.nonEmpty))
      case other =>
        Consequence.resourceInvalid(s"Unsupported normalization kind: $other")
    }
  }

  private def _normalization_kind(normalizer: NormalizationRule): String =
    normalizer.kind.value.trim.toLowerCase(java.util.Locale.ROOT).replace('-', '_')

  private def _iso_date(value: String): Option[LocalDate] = {
    val text = value.trim
    Try(LocalDate.parse(text))
      .orElse(Try(LocalDate.from(DateTimeFormatter.ISO_DATE_TIME.parse(text))))
      .toOption
  }

  private def _date_time_context(using
      executioncontext: ExecutionContext,
      extractioncontext: ExtractRecordsContext
  ): FlexibleDateTimeParser.Context = {
    val timezone = extractioncontext.timezone.getOrElse(executioncontext.core.timezone)
    val referencedate = extractioncontext.referencedate.getOrElse(
      LocalDate.now(executioncontext.core.clock.withZone(timezone))
    )
    FlexibleDateTimeParser.Context(
      extractioncontext.locale.getOrElse(executioncontext.core.locale),
      timezone,
      referencedate
    )
  }

  private def _stop_word_values(
      normalizer: NormalizationRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Vector[String]] = {
    val invalidnames = normalizer.parameters.filterNot(_.name.value == "value")
    val values = normalizer.parameters.map(_.value.value)
    if (invalidnames.nonEmpty)
      Consequence.resourceInvalid(
        "remove_stop_words accepts only value parameters"
      )
    else if (values.isEmpty)
      Consequence.resourceInvalid(
        "remove_stop_words requires at least one non-empty value parameter"
      )
    else
      values
        .traverse(value =>
          TextNormalizer
            .normalize(_normalization_request(value))
            .map(_.text)
        )
        .flatMap { canonical =>
          if (canonical.forall(_.nonEmpty)) Consequence.success(canonical)
          else
            Consequence.resourceInvalid(
              "remove_stop_words requires non-empty canonical value parameters"
            )
        }
  }

  private def _literal_replacement(
      normalizer: NormalizationRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[(String, String)] = {
    val invalidnames = normalizer.parameters.filterNot(x =>
      x.name.value == "from" || x.name.value == "to"
    )
    val fromvalues = normalizer.parameters.filter(_.name.value == "from").map(_.value.value)
    val tovalues = normalizer.parameters.filter(_.name.value == "to").map(_.value.value)
    if (invalidnames.nonEmpty)
      Consequence.resourceInvalid(
        "replace_literal accepts only from and to parameters"
      )
    else if (fromvalues.size != 1 || tovalues.size != 1)
      Consequence.resourceInvalid(
        "replace_literal requires exactly one from and one to parameter"
      )
    else
      for {
        from <- TextNormalizer
          .normalize(_normalization_request(fromvalues.head))
          .map(_.text)
        to <- TextNormalizer
          .normalize(_normalization_request(tovalues.head))
          .map(_.text)
        result <-
          if (from.nonEmpty) Consequence.success(from -> to)
          else
            Consequence.resourceInvalid(
              "replace_literal requires a non-empty canonical from parameter"
            )
      } yield result
  }

  private def _alias_map(
      normalizer: NormalizationRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Vector[(String, String)]] = {
    val invalidnames = normalizer.parameters.filterNot(x =>
      x.name.value == "from" || x.name.value == "to"
    )
    val fromvalues = normalizer.parameters.filter(_.name.value == "from").map(_.value.value)
    val tovalues = normalizer.parameters.filter(_.name.value == "to").map(_.value.value)
    if (invalidnames.nonEmpty)
      Consequence.resourceInvalid("alias_map accepts only from and to parameters")
    else if (fromvalues.isEmpty || fromvalues.size != tovalues.size)
      Consequence.resourceInvalid(
        "alias_map requires one or more matching from and to parameters"
      )
    else
      fromvalues
        .zip(tovalues)
        .traverse { case (from, to) =>
          for {
            canonicalfrom <- TextNormalizer
              .normalize(_normalization_request(from))
              .map(_.text)
            canonicalto <- TextNormalizer
              .normalize(_normalization_request(to))
              .map(_.text)
            result <-
              if (canonicalfrom.nonEmpty && canonicalto.nonEmpty)
                Consequence.success(canonicalfrom -> canonicalto)
              else
                Consequence.resourceInvalid(
                  "alias_map requires non-empty canonical from and to parameters"
                )
          } yield result
        }
        .flatMap { aliases =>
          val duplicatekeys = aliases.groupMapReduce(_._1)(_ => 1)(_ + _)
            .collect { case (key, count) if count > 1 => key }
          if (duplicatekeys.isEmpty) Consequence.success(aliases)
          else
            Consequence.resourceInvalid(
              s"alias_map canonical from parameters must be unique: ${duplicatekeys.toVector.sorted.mkString(", ")}"
            )
        }
  }

  private def _edge_values(
      normalizer: NormalizationRule,
      kind: String
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Vector[String]] = {
    val invalidnames = normalizer.parameters.filterNot(_.name.value == "value")
    val values = normalizer.parameters.map(_.value.value)
    if (invalidnames.nonEmpty)
      Consequence.resourceInvalid(s"$kind accepts only value parameters")
    else if (values.isEmpty)
      Consequence.resourceInvalid(
        s"$kind requires at least one non-empty value parameter"
      )
    else
      values
        .traverse(value =>
          TextNormalizer
            .normalize(_normalization_request(value))
            .map(_.text)
        )
        .flatMap { canonical =>
          if (canonical.forall(_.nonEmpty)) Consequence.success(canonical)
          else
            Consequence.resourceInvalid(
              s"$kind requires non-empty canonical value parameters"
            )
        }
  }

  private def _remove_edges(
      text: String,
      values: Vector[String],
      kind: String
  )(using ExecutionContext, ExtractRecordsContext): Consequence[String] =
    values.foldLeft(Consequence.success(text)) { (result, value) =>
      result.flatMap { current =>
        val removed = kind match {
          case "remove_prefixes" if current.startsWith(value) =>
            current.substring(value.length)
          case "remove_suffixes" if current.endsWith(value) =>
            current.substring(0, current.length - value.length)
          case _ => current
        }
        if (removed == current) Consequence.success(current)
        else
          TextNormalizer
            .normalize(_normalization_request(removed))
            .map(_.text)
      }
    }

  private def _apply_filters(
      records: Vector[ExtractedRecord],
      filters: Vector[RecordFilterRule]
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Vector[ExtractedRecord]] =
    records.traverse {
      case rejected @ ExtractedRecord(None, _, _, _) =>
        Consequence.success(rejected)
      case extracted @ ExtractedRecord(
            Some(record),
            sourceindex,
            provenance,
            diagnostics
          ) =>
        _first_filter_rejection(record, filters).map {
          case Some(diagnostic) =>
            ExtractedRecord(
              None,
              sourceindex,
              provenance,
              diagnostics :+ diagnostic
            )
          case None => extracted
        }
    }

  private def _first_filter_rejection(
      record: Record,
      filters: Vector[RecordFilterRule]
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Option[ScrapeDiagnostic]] =
    filters.foldLeft(Consequence.success(Option.empty[ScrapeDiagnostic])) {
      (result, filter) =>
        result.flatMap {
          case rejection @ Some(_) => Consequence.success(rejection)
          case None => _filter_rejection(record, filter)
        }
    }

  private[scraper] def filterRejection(
      record: Record,
      filter: RecordFilterRule
  )(using ExecutionContext): Consequence[Option[ScrapeDiagnostic]] = {
    given ExtractRecordsContext = ExtractRecordsContext.empty
    _filter_rejection(record, filter)
  }

  private def _filter_rejection(
      record: Record,
      filter: RecordFilterRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Option[ScrapeDiagnostic]] =
    _filter_kind(filter) match {
      case kind @ (
            "exclude_exact" | "exclude_prefix" | "exclude_contains" | "include_prefix"
          ) =>
        val fieldname = _filter_field_name(filter).get
        val actual = _filter_values(record, fieldname)
        _canonical_filter_values(filter).map { expected =>
          val rejected = kind match {
            case "exclude_exact" => actual.exists(expected.contains)
            case "exclude_prefix" => _has_prefix_match(actual, expected)
            case "exclude_contains" => _has_contains_match(actual, expected)
            case "include_prefix" => !_has_prefix_match(actual, expected)
          }
          Option.when(rejected) {
            _diagnostic(
              "record_rejected",
              s"Record rejected by $kind filter",
              Some(fieldname),
              None,
              None,
              None
            )
          }
        }
      case kind @ ("include_url_host" | "exclude_url_host") =>
        val fieldname = _filter_field_name(filter).get
        val actual = _filter_values(record, fieldname).flatMap(_url_host)
        _canonical_filter_hosts(filter).map { expected =>
          val matched = actual.exists(expected.contains)
          val rejected =
            if (kind == "include_url_host") !matched
            else matched
          Option.when(rejected) {
            _diagnostic(
              "record_rejected",
              s"Record rejected by $kind filter",
              Some(fieldname),
              None,
              None,
              None
            )
          }
        }
      case kind @ ("include_url_path_prefix" | "exclude_url_path_prefix") =>
        val fieldname = _filter_field_name(filter).get
        val actual = _filter_values(record, fieldname).flatMap(_url_raw_path)
        _canonical_filter_path_prefixes(filter).map { expected =>
          val matched = _has_prefix_match(actual, expected)
          val rejected =
            if (kind == "include_url_path_prefix") !matched
            else matched
          Option.when(rejected) {
            _diagnostic(
              "record_rejected",
              s"Record rejected by $kind filter",
              Some(fieldname),
              None,
              None,
              None
            )
          }
        }
      case "include_length" =>
        val fieldname = _filter_field_name(filter).get
        val actual = _filter_values(record, fieldname)
        _length_bounds(filter).map { case (minimum, maximum) =>
          val matched = actual.exists { value =>
            val length = value.codePointCount(0, value.length)
            minimum.forall(length >= _) && maximum.forall(length <= _)
          }
          Option.when(!matched) {
            _diagnostic(
              "record_rejected",
              "Record rejected by include_length filter",
              Some(fieldname),
              None,
              None,
              None
            )
          }
        }
      case other =>
        Consequence.resourceInvalid(s"Unsupported record filter kind: $other")
    }

  private def _has_prefix_match(
      actual: Vector[String],
      expected: Vector[String]
  ): Boolean =
    actual.exists(value => expected.exists(value.startsWith))

  private def _has_contains_match(
      actual: Vector[String],
      expected: Vector[String]
  ): Boolean =
    actual.exists(value => expected.exists(value.contains))

  private def _filter_values(record: Record, fieldname: String): Vector[String] =
    record
      .getVector(fieldname)
      .map(_.flatMap(value => Option(value).map(_.toString)))
      .getOrElse(record.getAny(fieldname).map(_.toString).toVector)

  private def _filter_kind(filter: RecordFilterRule): String =
    filter.kind.value.trim.toLowerCase(java.util.Locale.ROOT).replace('-', '_')

  private def _filter_field_name(filter: RecordFilterRule): Option[String] =
    filter.field_name.map(_.value.trim).filter(_.nonEmpty)

  private def _filter_rule_values(
      filter: RecordFilterRule
  ): Consequence[Vector[String]] = {
    val invalidnames = filter.parameters.filterNot(_.name.value == "value")
    val values = filter.value.map(_.value).toVector ++ filter.parameters.map(_.value.value)
    if (invalidnames.nonEmpty)
      Consequence.resourceInvalid(
        s"${_filter_kind(filter)} accepts only value parameters"
      )
    else if (values.exists(_.trim.isEmpty))
      Consequence.resourceInvalid(
        s"${_filter_kind(filter)} requires non-empty parameter values"
      )
    else
      Consequence.success(values)
  }

  private def _canonical_filter_values(
      filter: RecordFilterRule
  )(using ExecutionContext, ExtractRecordsContext): Consequence[Vector[String]] =
    _filter_rule_values(filter).flatMap(
      _.traverse(value =>
        TextNormalizer
          .normalize(_normalization_request(value))
          .map(_.text)
      )
    )

  private def _canonical_filter_hosts(
      filter: RecordFilterRule
  ): Consequence[Vector[String]] =
    _filter_rule_values(filter).flatMap(
      _.traverse { value =>
        _canonical_host(value) match {
          case Some(host) => Consequence.success(host)
          case None =>
            Consequence.resourceInvalid(
              s"${_filter_kind(filter)} requires a DNS host without scheme, port, path, or query"
            )
        }
      }
    )

  private def _canonical_filter_path_prefixes(
      filter: RecordFilterRule
  ): Consequence[Vector[String]] =
    _filter_rule_values(filter).flatMap(
      _.traverse(value => _canonical_filter_path_prefix(filter, value))
    )

  private def _length_bounds(
      filter: RecordFilterRule
  ): Consequence[(Option[Int], Option[Int])] = {
    val invalidnames = filter.parameters.filterNot(x =>
      x.name.value == "min" || x.name.value == "max"
    )
    val minimumvalues = filter.parameters.filter(_.name.value == "min").map(_.value.value)
    val maximumvalues = filter.parameters.filter(_.name.value == "max").map(_.value.value)
    if (invalidnames.nonEmpty)
      Consequence.resourceInvalid(
        "include_length accepts only min and max parameters"
      )
    else if (minimumvalues.size > 1 || maximumvalues.size > 1)
      Consequence.resourceInvalid(
        "include_length accepts at most one min and one max parameter"
      )
    else if (minimumvalues.isEmpty && maximumvalues.isEmpty)
      Consequence.resourceInvalid(
        "include_length requires a min or max parameter"
      )
    else
      for {
        minimum <- _length_bound("min", minimumvalues.headOption)
        maximum <- _length_bound("max", maximumvalues.headOption)
        result <-
          if ((minimum, maximum).mapN(_ <= _).getOrElse(true))
            Consequence.success(minimum -> maximum)
          else
            Consequence.resourceInvalid(
              "include_length requires min to be less than or equal to max"
            )
      } yield result
  }

  private def _length_bound(
      name: String,
      value: Option[String]
  ): Consequence[Option[Int]] =
    value match {
      case None => Consequence.success(None)
      case Some(candidate) =>
        candidate.trim.toIntOption match {
          case Some(number) if number >= 0 => Consequence.success(Some(number))
          case _ =>
            Consequence.resourceInvalid(
              s"include_length $name must be a non-negative integer"
            )
        }
    }

  private def _canonical_filter_path_prefix(
      filter: RecordFilterRule,
      value: String
  ): Consequence[String] = {
    val candidate = value.trim
    try {
      val uri = URI.create(candidate)
      if (
        candidate.startsWith("/") &&
        Option(uri.getScheme).isEmpty &&
        Option(uri.getRawAuthority).isEmpty &&
        Option(uri.getRawQuery).isEmpty &&
        Option(uri.getRawFragment).isEmpty &&
        Option(uri.getRawPath).contains(candidate)
      )
        Consequence.success(candidate)
      else
        Consequence.resourceInvalid(
          s"${_filter_kind(filter)} requires a raw path prefix without scheme, authority, query, or fragment"
        )
    } catch {
      case _: IllegalArgumentException =>
        Consequence.resourceInvalid(
          s"${_filter_kind(filter)} requires a valid raw path prefix"
        )
    }
  }

  private def _url_host(value: String): Option[String] =
    try {
      val uri = URI.create(value)
      Option(uri.getHost)
        .orElse(Option(uri.getRawAuthority).flatMap(_authority_dns_host))
        .flatMap(_canonical_host)
    }
    catch { case _: IllegalArgumentException => None }

  private def _url_raw_path(value: String): Option[String] =
    try {
      val uri = URI.create(value)
      Option.when(uri.isAbsolute && Option(uri.getRawAuthority).nonEmpty)(
        uri.getRawPath
      ).flatMap(Option(_))
    } catch {
      case _: IllegalArgumentException => None
    }

  private def _authority_dns_host(authority: String): Option[String] = {
    val hostport = authority.substring(authority.lastIndexOf('@') + 1)
    val separator = hostport.lastIndexOf(':')
    if (hostport.startsWith("["))
      None
    else if (separator < 0)
      Option(hostport).filter(_.nonEmpty)
    else {
      val port = hostport.substring(separator + 1)
      Option.when(port.nonEmpty && port.forall(_.isDigit))(
        hostport.substring(0, separator)
      ).filter(_.nonEmpty)
    }
  }

  private def _canonical_host(value: String): Option[String] = {
    val candidate = value.trim.stripSuffix(".")
    if (
      candidate.isEmpty ||
      candidate.exists(_.isWhitespace) ||
      candidate.exists("/:?#@".contains(_))
    )
      None
    else
      try {
        val ascii = IDN.toASCII(candidate).toLowerCase(java.util.Locale.ROOT)
        Option(URI.create(s"https://$ascii").getHost)
          .filter(_ == ascii)
      } catch {
        case _: IllegalArgumentException => None
      }
  }

  private def _targets(
      element: Element,
      selector: Option[String]
  ): Consequence[Vector[Element]] =
    selector match {
      case Some(value) => _select(element, value)
      case None        => Consequence.success(Vector(element))
    }

  private def _attributes(
      elements: Vector[Element],
      attributename: Option[String],
      resolved: Boolean,
      baseurl: Option[String]
  ): Vector[String] =
    attributename.toVector.flatMap { name =>
      elements.map { element =>
        if (resolved) {
          val raw = element.attr(name)
          if (raw.trim.isEmpty)
            ""
          else {
            val absolute = element.absUrl(name)
            if (absolute.nonEmpty) absolute
            else _resolve_url(baseurl, raw).getOrElse("")
          }
        } else {
          element.attr(name)
        }
      }
    }

  private def _resolve_url(
      baseurl: Option[String],
      value: String
  ): Option[String] =
    baseurl.flatMap { base =>
      try Some(URI.create(base).resolve(value).toString)
      catch { case _: IllegalArgumentException => None }
    }

  private def _following_siblings_text(
      element: Element,
      stopselector: Option[String],
      maxelements: Option[Int]
  ): Consequence[Vector[String]] =
    try {
      val limit = _bounded_limit(maxelements)
      Consequence.success(
        element
          .nextElementSiblings()
          .asScala
          .toVector
          .takeWhile(x => !stopselector.exists(x.is))
          .take(limit)
          .map(_.text())
      )
    } catch {
      case e: org.jsoup.select.Selector.SelectorParseException =>
        Consequence.resourceInvalid(
          s"Invalid stop CSS selector '${stopselector.getOrElse("")}': ${e.getMessage}"
        )
      case e: IllegalArgumentException =>
        Consequence.resourceInvalid(
          s"Invalid stop CSS selector '${stopselector.getOrElse("")}': ${e.getMessage}"
        )
    }

  private def _bounded_values(
      values: Vector[Any],
      maxelements: Option[Int],
      maxchars: Option[Int]
  ): Option[Any] = {
    val normalized = values
      .flatMap {
        case null => None
        case value: String =>
          Option(
            HtmlPageExtractor
              .compactText(value, maxchars.getOrElse(Int.MaxValue))
          ).filter(_.nonEmpty)
        case value => Some(value)
      }
      .take(_bounded_limit(maxelements))
    normalized match {
      case Vector()      => None
      case Vector(value) => Some(value)
      case values        => Some(values)
    }
  }

  private def _json_ld_values(
      source: String,
      path: String,
      schematype: Option[String]
  ): Vector[Any] =
    parse(source).toOption.toVector
      .flatMap(_json_ld_nodes)
      .filter(node => schematype.forall(_json_ld_type(node, _)))
      .flatMap(node => _json_path(node, path))
      .flatMap(_json_scalar)

  private def _json_ld_nodes(source: Json): Vector[Json] =
    source.asArray match {
      case Some(values) => values.toVector.flatMap(_json_ld_nodes)
      case None =>
        source.asObject match {
          case Some(value) =>
            val graph = value("@graph").toVector.flatMap(
              _.asArray.toVector.flatten.flatMap(_json_ld_nodes)
            )
            source +: graph
          case None => Vector.empty
        }
    }

  private def _json_ld_type(source: Json, expected: String): Boolean =
    source.hcursor.get[String]("@type").toOption.exists(
      _.equalsIgnoreCase(expected)
    ) || source.hcursor.get[Vector[String]]("@type").toOption.exists(
      _.exists(_.equalsIgnoreCase(expected))
    )

  private def _json_path(source: Json, path: String): Vector[Json] =
    path.split("\\.").toVector.map(_.trim).filter(_.nonEmpty)
      .foldLeft(Vector(source)) { (values, name) =>
        values.flatMap { value =>
          value.asObject.flatMap(_(name)).toVector.flatMap { selected =>
            selected.asArray.map(_.toVector).getOrElse(Vector(selected))
          }
        }
      }

  private def _json_scalar(source: Json): Vector[Any] =
    source.asString.toVector ++
      source.asNumber.map(_.toString).toVector ++
      source.asBoolean.map(_.toString).toVector

  private def _bounded_joined_text(
      values: Vector[String],
      maxchars: Option[Int]
  ): Option[Any] =
    Option(
      HtmlPageExtractor.compactText(
        values.mkString(" "),
        maxchars.getOrElse(Int.MaxValue)
      )
    ).filter(_.nonEmpty)

  private def _window[A](
      values: Vector[A],
      offset: Option[Int],
      limit: Option[Int]
  ): Vector[A] =
    values.drop(offset.getOrElse(0).max(0)).take(_bounded_limit(limit))

  private def _limit_diagnostics(
      total: Int,
      offset: Option[Int],
      limit: Option[Int],
      selector: Option[String]
  ): Vector[ScrapeDiagnostic] = {
    val start = offset.getOrElse(0).max(0).min(total)
    val available = total - start
    val returned = available.min(_bounded_limit(limit))
    Option
      .when(available > returned)(
        _diagnostic(
          "limit_reached",
          s"Result window returned $returned of $available available records",
          None,
          selector,
          None,
          None
        )
      )
      .toVector
  }

  private def _bounded_limit(limit: Option[Int]): Int =
    limit.getOrElse(_default_limit).max(0).min(_maximum_limit)

  private def _deduplicate(
      records: Vector[ExtractedRecord],
      fields: Vector[String]
  ): Vector[ExtractedRecord] =
    if (fields.isEmpty)
      records
    else
      records
        .foldLeft((Vector.empty[ExtractedRecord], Set.empty[Vector[String]])) {
          case ((result, seen), extracted) =>
            extracted.record match {
              case Some(record) =>
                val key = fields.map(field =>
                  record.getAny(field).map(_.toString).getOrElse("")
                )
                if (seen.contains(key)) (result, seen)
                else (result :+ extracted, seen + key)
              case None => (result, seen)
            }
        }
        ._1
}
