/*
 * @since   Jul. 10, 2026
 * @version Jul. 13, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.GivenWhenThen
import org.simplemodeling.textus.scraper.impl.{HtmlPageExtractor, ScrapeErrorKind, SourceNavigationOptions, StaticSiteNavigator, StaticSourceLoader}

final class StaticScraperSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  "HtmlPageExtractor" should {
    "extract compact text and same-origin candidate links" in {
      Given("museum HTML with one same-origin candidate and unrelated links")
      val html = """
<html><head><title>Sample Museum</title></head><body>
<nav><a href="/exhibitions/current.html">Current exhibitions</a><a href="https://other.example/exhibitions">External</a><a href="/assets/site.css">CSS</a></nav>
<main><h1>Sample Museum</h1><p>Current exhibition text.</p></main>
</body></html>
"""

      When("the page is converted into bounded scraper context")
      val page = HtmlPageExtractor.extract("https://museum.example/", 200, html).get

      Then("visible text and only the navigable same-origin link remain")
      page.title shouldBe Some("Sample Museum")
      page.text should include("Current exhibition text")
      page.links.map(_.url) should contain("https://museum.example/exhibitions/current.html")
      page.links.map(_.url) should not contain "https://other.example/exhibitions"
    }
  }

  "StaticSiteNavigator" should {
    "rank exhibition links ahead of unrelated links" in {
      Given("a museum navigation area containing relevant and unrelated links")
      val html = """
<html><body>
<a href="/about/">About</a>
<a href="/schedule/">Schedule</a>
<a href="/exhibitions/">Exhibitions</a>
</body></html>
"""

      When("candidate links are ranked by exhibition vocabulary")
      val links = StaticSiteNavigator.candidateLinks(java.net.URI.create("https://museum.example/"), html)

      Then("exhibition and schedule links remain while the unrelated page is omitted")
      links.map(_.url) should contain("https://museum.example/exhibitions/")
      links.map(_.url) should contain("https://museum.example/schedule/")
      links.map(_.url) should not contain "https://museum.example/about/"
    }

    "respect the configured page text limit" in {
      Given("a source page longer than the configured visible-text limit")
      val body = "<html><body>" + ("x" * 100) + "</body></html>"

      When("the source page is extracted with a twelve-character limit")
      val page = HtmlPageExtractor.extract("https://museum.example/", 200, body, SourceNavigationOptions(maxTextChars = 12)).get

      Then("the visible text is bounded without rejecting the page")
      page.text.length shouldBe 12
    }

    "classify network, source, and parse failures without exposing source bodies" in {
      Given("deterministic source loaders for each navigation failure family")
      val url = "https://museum.example/exhibitions/"
      val secretbody = "<html><body>private source text</body></html>"
      val networkresult = StaticSiteNavigator.load_context(
        Vector(url),
        _ => StaticSourceLoader.Failed(ScrapeErrorKind.NetworkError, "planned timeout")
      )
      val sourceresult = StaticSiteNavigator.load_context(
        Vector(url),
        _ => StaticSourceLoader.Loaded(url, 503, secretbody)
      )
      val parseresult = StaticSiteNavigator.load_context(
        Vector(url),
        _ => StaticSourceLoader.Loaded(url, 200, "<html><body> </body></html>")
      )

      When("the navigator classifies each failed acquisition")
      val failures = Vector(networkresult, sourceresult, parseresult)
        .flatMap(_.failures)

      Then("each result exposes a bounded machine-facing error kind")
      failures.map(_.kind) shouldBe Vector(
        ScrapeErrorKind.NetworkError,
        ScrapeErrorKind.SourceError,
        ScrapeErrorKind.ParseError
      )
      all(failures.map(_.message)) should not include "private source text"
    }

    "retain successful context pages when one linked page fails" in {
      Given("one valid seed page linking to one unavailable exhibition page")
      val seedurl = "https://museum.example/"
      val detailurl = "https://museum.example/exhibitions/current.html"
      val seedbody =
        s"<html><body><p>Current museum context</p><a href=\"$detailurl\">Exhibitions</a></body></html>"

      When("the bounded navigator visits both pages")
      val result = StaticSiteNavigator.load_context(
        Vector(seedurl),
        {
          case `seedurl` => StaticSourceLoader.Loaded(seedurl, 200, seedbody)
          case `detailurl` =>
            StaticSourceLoader.Failed(
              ScrapeErrorKind.NetworkError,
              "planned detail timeout"
            )
          case other =>
            StaticSourceLoader.Failed(
              ScrapeErrorKind.SourceError,
              s"unexpected fixture URL: $other"
            )
        },
        SourceNavigationOptions(maxPages = 2)
      )

      Then("the successful page and structured linked failure are both retained")
      result.pages.map(_.url) shouldBe Vector(seedurl)
      result.failures.map(_.kind) shouldBe Vector(ScrapeErrorKind.NetworkError)
      result.failures.head.message should include(detailurl)
    }
  }
}
