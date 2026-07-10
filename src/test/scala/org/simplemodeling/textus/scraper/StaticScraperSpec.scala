/*
 * @since   Jul. 10, 2026
 * @version Jul. 10, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers
import org.simplemodeling.textus.scraper.impl.{HtmlPageExtractor, SourceNavigationOptions, StaticSiteNavigator}

final class StaticScraperSpec extends AnyWordSpec with Matchers {
  "HtmlPageExtractor" should {
    "extract compact text and same-origin candidate links" in {
      val html = """
<html><head><title>Sample Museum</title></head><body>
<nav><a href="/exhibitions/current.html">Current exhibitions</a><a href="https://other.example/exhibitions">External</a><a href="/assets/site.css">CSS</a></nav>
<main><h1>Sample Museum</h1><p>Current exhibition text.</p></main>
</body></html>
"""
      val page = HtmlPageExtractor.extract("https://museum.example/", 200, html).get

      page.title shouldBe Some("Sample Museum")
      page.text should include("Current exhibition text")
      page.links.map(_.url) should contain("https://museum.example/exhibitions/current.html")
      page.links.map(_.url) should not contain "https://other.example/exhibitions"
    }
  }

  "StaticSiteNavigator" should {
    "rank exhibition links ahead of unrelated links" in {
      val html = """
<html><body>
<a href="/about/">About</a>
<a href="/schedule/">Schedule</a>
<a href="/exhibitions/">Exhibitions</a>
</body></html>
"""
      val links = StaticSiteNavigator.candidateLinks(java.net.URI.create("https://museum.example/"), html)

      links.map(_.url) should contain("https://museum.example/exhibitions/")
      links.map(_.url) should contain("https://museum.example/schedule/")
      links.map(_.url) should not contain "https://museum.example/about/"
    }

    "respect the configured page text limit" in {
      val body = "<html><body>" + ("x" * 100) + "</body></html>"
      val page = HtmlPageExtractor.extract("https://museum.example/", 200, body, SourceNavigationOptions(maxTextChars = 12)).get

      page.text.length shouldBe 12
    }
  }
}
