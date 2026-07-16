/*
 * @since   Jul. 13, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import java.nio.charset.StandardCharsets
import scala.io.Source
import cats.syntax.all.*
import io.circe.Json
import io.circe.parser.parse
import org.goldenport.Consequence
import org.goldenport.record.Record
import org.simplemodeling.textus.scraper.datatype.{ExtractionRuleName, ExtractionRuleVersion}
import org.simplemodeling.textus.scraper.value.ExtractionRule

private[scraper] object NamedExtractionRules {
  val configurationKey = "textus.scraper.extraction-rules"

  private val _packaged_resource =
    "/textus-scraper/extraction-rules.json"
  private val _identifier_pattern = "[A-Za-z0-9][A-Za-z0-9._-]*".r

  private final case class Entry(
      name: String,
      version: String,
      isdefault: Boolean,
      rule: ExtractionRule
  )

  def resolve(
      name: String,
      version: Option[String],
      configuredcatalog: Option[String]
  ): Consequence[ExtractionRule] =
    for {
      normalizedname <- _identifier("rule_name", name)
      normalizedversion <- version.traverse(_identifier("rule_version", _))
      configured <- configuredcatalog
        .traverse(_catalog("configured", _))
        .map(_.getOrElse(Vector.empty))
      packaged <- _packaged_catalog
      rule <- _select(
        normalizedname,
        normalizedversion,
        configured,
        packaged
      )
    } yield rule

  private def _identifier(label: String, value: String): Consequence[String] = {
    val normalized = value.trim
    if (_identifier_pattern.matches(normalized))
      Consequence.success(normalized)
    else
      Consequence.resourceInvalid(
        s"ExtractRecords $label is invalid: $value"
      )
  }

  private def _select(
      name: String,
      version: Option[String],
      configured: Vector[Entry],
      packaged: Vector[Entry]
  ): Consequence[ExtractionRule] = {
    val sources = Vector(configured, packaged)
    val selected = version match {
      case Some(requested) =>
        sources.iterator
          .flatMap(_.find(x => x.name == name && x.version == requested))
          .toSeq
          .headOption
      case None =>
        sources.iterator
          .flatMap(_.find(x => x.name == name && x.isdefault))
          .toSeq
          .headOption
    }
    selected
      .map(x => Consequence.success(x.rule))
      .getOrElse {
        val requested = version.map(x => s" version $x").getOrElse("")
        Consequence.resourceInvalid(
          s"Named extraction rule not found: $name$requested"
        )
      }
  }

  private def _packaged_catalog: Consequence[Vector[Entry]] =
    Option(getClass.getResourceAsStream(_packaged_resource)) match {
      case Some(input) =>
        try {
          _catalog(
            "packaged",
            Source
              .fromInputStream(input, StandardCharsets.UTF_8.name())
              .mkString
          )
        } finally {
          input.close()
        }
      case None =>
        Consequence.resourceInvalid(
          s"Packaged extraction rule catalog not found: ${_packaged_resource.drop(1)}"
        )
    }

  private def _catalog(
      source: String,
      content: String
  ): Consequence[Vector[Entry]] =
    parse(content) match {
      case Left(error) =>
        Consequence.resourceInvalid(
          s"$source extraction rule catalog is invalid JSON: ${error.message}"
        )
      case Right(json) =>
        json.hcursor.downField("rules").focus.flatMap(_.asArray) match {
          case None =>
            Consequence.resourceInvalid(
              s"$source extraction rule catalog requires a rules array"
            )
          case Some(values) =>
            values.toVector.zipWithIndex
              .traverse { case (value, index) =>
                _entry(source, index, value)
              }
              .flatMap(_validate_catalog(source, _))
        }
    }

  private def _entry(
      source: String,
      index: Int,
      json: Json
  ): Consequence[Entry] =
    json.asObject match {
      case None =>
        Consequence.resourceInvalid(
          s"$source extraction rule entry $index must be an object"
        )
      case Some(fields) =>
        for {
          name <- Consequence.fromOption(
              fields("name").flatMap(_.asString),
              s"$source extraction rule entry $index requires name"
            )
            .flatMap(_identifier("name", _))
          version <- Consequence.fromOption(
              fields("version").flatMap(_.asString),
              s"$source extraction rule entry $index requires version"
            )
            .flatMap(_identifier("version", _))
          isdefault = fields("default").flatMap(_.asBoolean).getOrElse(false)
          record = _json_object_record(
            fields.remove("default").add("name", Json.fromString(name))
              .add("version", Json.fromString(version))
          )
          rule <- ExtractionRule.createC(record)
        } yield Entry(
          name,
          version,
          isdefault,
          rule.copy(
            name = Some(ExtractionRuleName(name)),
            version = Some(ExtractionRuleVersion(version))
          )
        )
    }

  private def _validate_catalog(
      source: String,
      entries: Vector[Entry]
  ): Consequence[Vector[Entry]] = {
    val duplicateversions = entries
      .groupMapReduce(x => x.name -> x.version)(_ => 1)(_ + _)
      .collect { case ((name, version), count) if count > 1 => s"$name:$version" }
      .toVector
      .sorted
    val duplicatedefaults = entries
      .filter(_.isdefault)
      .groupMapReduce(_.name)(_ => 1)(_ + _)
      .collect { case (name, count) if count > 1 => name }
      .toVector
      .sorted
    if (duplicateversions.nonEmpty)
      Consequence.resourceInvalid(
        s"$source extraction rule catalog has duplicate versions: ${duplicateversions.mkString(", ")}"
      )
    else if (duplicatedefaults.nonEmpty)
      Consequence.resourceInvalid(
        s"$source extraction rule catalog has multiple defaults: ${duplicatedefaults.mkString(", ")}"
      )
    else
      Consequence.success(entries)
  }

  private def _json_object_record(
      value: io.circe.JsonObject
  ): Record =
    Record.dataAuto(
      value.toVector.map { case (key, json) =>
        key -> _json_record_value(json)
      }*
    )

  private def _json_record_value(value: Json): Any =
    value.asString
      .orElse(value.asBoolean.map(java.lang.Boolean.valueOf))
      .orElse(value.asNumber.flatMap(_.toInt).map(Int.box))
      .orElse(value.asNumber.flatMap(_.toLong).map(Long.box))
      .orElse(value.asNumber.map(x => Double.box(x.toDouble)))
      .orElse(value.asObject.map(_json_object_record))
      .orElse(value.asArray.map(_.map(_json_record_value)))
      .orNull
}
