/*
 * @since   Jul. 10, 2026
 * @version Jul. 13, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import org.goldenport.cncf.spi.SpiOperationProvider
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.api.TextusScraperApi

final class ComponentFactorySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "ComponentFactory" should {
    "expose a primary component factory" in {
      Given("the handwritten Textus Scraper bundle factory")
      val factory = new impl.ComponentFactory()

      When("CNCF asks for its primary factory")
      val primary = factory.primaryFactory

      Then("the bundle exposes a concrete primary component factory")
      primary should not be null
    }

    "publish the generated TextusScraper component API operations" in {
      Given("the generated TextusScraper component API provider")
      val provider = TextusScraperApi.Provider

      When("CNCF asks which operations the provider exposes")
      val operations = provider
        .asInstanceOf[SpiOperationProvider]
        .spiOperations(TextusScraperApi.contract.name)
        .map(_.operation)

      Then("fetch, navigation, DOM selection, record extraction, and event extraction are public operations")
      operations should contain allOf (
        "FetchPage",
        "RenderPage",
        "NavigateSite",
        "SelectDomElements",
        "ExtractRecords",
        "ExtractEvents"
      )
    }

    "package an authoritative component manual for static and browser-backed scraping" in {
      Given("the human-authored HTML and Markdown component manuals")
      val docs = Vector(
        Paths.get("src/main/web/docs/user-guide.html"),
        Paths.get("src/main/web/docs/user-guide.md")
      )

      When("the packaged manual sources are inspected")
      val contents = docs.map(path => Files.readString(path, StandardCharsets.UTF_8))

      Then("both formats document the separate manual route and explicit RenderPage boundary")
      docs.foreach(path => Files.isRegularFile(path) shouldBe true)
      contents.foreach { content =>
        content should include ("/man/textus-scraper")
        content should include ("RenderPage")
        content should include ("ToolchainRunner")
        content should include ("/help/textus-scraper")
      }
    }
  }
}
