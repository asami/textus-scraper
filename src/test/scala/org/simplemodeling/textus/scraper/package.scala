/*
 * @since   Jul. 15, 2026
 * @version Jul. 17, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus

import scala.language.implicitConversions
import org.simplemodeling.textus.scraper.datatype.*

package object scraper {
  given Conversion[String, BrowserEngine] = BrowserEngine.apply
  given Conversion[String, BrowserName] = BrowserName.apply
  given Conversion[String, BrowserUserAgent] = BrowserUserAgent.apply
  given Conversion[String, CssSelector] = CssSelector.apply
  given Conversion[String, ExtractionRuleName] = ExtractionRuleName.apply
  given Conversion[String, ExtractionRuleVersion] = ExtractionRuleVersion.apply
  given Conversion[String, HtmlAttributeName] = HtmlAttributeName.apply
  given Conversion[String, LinkKeyword] = LinkKeyword.apply
  given Conversion[String, NormalizationKind] = NormalizationKind.apply
  given Conversion[String, RecordFilterKind] = RecordFilterKind.apply
  given Conversion[String, ScrapeErrorKind] = ScrapeErrorKind.apply
  given Conversion[String, ScrapeErrorMessage] = ScrapeErrorMessage.apply
  given Conversion[String, ScrapeUrl] = ScrapeUrl.apply
  given Conversion[String, ScrapedEventDate] = ScrapedEventDate.apply
  given Conversion[String, ScrapedEventDescription] = ScrapedEventDescription.apply
  given Conversion[String, ScrapedEventTitle] = ScrapedEventTitle.apply
  given Conversion[String, ScrapedFieldName] = ScrapedFieldName.apply
  given Conversion[String, ScrapedFieldValue] = ScrapedFieldValue.apply
  given Conversion[String, ScrapedHtml] = ScrapedHtml.apply
  given Conversion[String, ScrapedText] = ScrapedText.apply
  given Conversion[String, ScrapedTimestamp] = ScrapedTimestamp.apply
  given Conversion[String, ScrapedTitle] = ScrapedTitle.apply
}
