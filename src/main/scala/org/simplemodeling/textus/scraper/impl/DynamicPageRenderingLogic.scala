/*
 * @since   Jul. 12, 2026
 * @version Jul. 12, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.toolchain.runner.{RenderWebPageRequest, ToolchainRunner}

final case class DynamicPageRenderRequest(
  url: String,
  waitUntil: Option[String],
  waitForSelector: Option[String],
  userAgent: Option[String],
  browserProfile: Option[String],
  timeoutSeconds: Option[Int],
  maxTextChars: Option[Int]
)

final case class DynamicRenderedPage(
  requestedUrl: String,
  page: ScrapedHtmlPage,
  renderedAt: String,
  engine: String,
  browser: String
)

object DynamicPageRenderingLogic {
  def render(
    runner: ToolchainRunner,
    request: DynamicPageRenderRequest
  )(using ExecutionContext): Consequence[DynamicRenderedPage] =
    for {
      maxtextchars <- _max_text_chars(request.maxTextChars)
      rendered <- runner.renderWebPage(RenderWebPageRequest(
        url = request.url,
        waitUntil = request.waitUntil,
        waitForSelector = request.waitForSelector,
        timeoutSeconds = request.timeoutSeconds,
        userAgent = request.userAgent,
        browserProfile = request.browserProfile
      ))
      page <- HtmlPageExtractor.extract(
        rendered.finalUrl,
        rendered.status.getOrElse(200),
        rendered.html,
        SourceNavigationOptions(maxTextChars = maxtextchars)
      ).map(Consequence.success).getOrElse(
        Consequence.resourceInvalid(s"Rendered page has no visible HTML content: ${request.url}")
      )
    } yield DynamicRenderedPage(
      rendered.requestedUrl,
      page,
      rendered.renderedAt,
      rendered.engine,
      rendered.browser
    )

  private def _max_text_chars(value: Option[Int]): Consequence[Int] =
    value match {
      case Some(x) if x < 1 || x > 100000 =>
        Consequence.resourceInvalid("maxTextChars must be between 1 and 100000")
      case Some(x) => Consequence.success(x)
      case None => Consequence.success(SourceNavigationOptions().maxTextChars)
    }
}
